package com.vayunmathur.appstore.data.play
// FIXTURE RELATIVE-TIME EXCEPTION: PlayRepository.withApi checks the cached dispensed-at stamp against the real wall clock (12h freshness window), so the fixture must seed relative to now or a fixed stamp would read as expired

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.Locale
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * PlayRepository.withApi session handling: without a cached session the
 * block never runs; with one, its result is returned; when the block
 * fails with an I/O error or 429 refusal the dead session is cycled and
 * retried once, and if refused a second time records the user-facing error.
 */
@RunWith(RobolectricTestRunner::class)
class PlayWithApiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun authData(email: String = "anon@example.org") =
        PlayAuthData.fromProperties(
            email = email,
            authToken = "auth-token",
            properties = DeviceInfoProvider.auroraProfile(context),
            locale = Locale.US,
            isAnonymous = true,
            aasToken = "aas-token",
        )

    private fun offlinePlayRepo() =
        PlayRepository(
            context,
            object : AnonymousAuthRepository() {
                override suspend fun ensureAuthData(
                    deviceProps: Properties,
                    dispenserUrls: List<String>,
                ): Result<PlayAuthData> = Result.failure(IOException("offline test double"))
            },
        )

    private fun repoWithSession(): PlayRepository {
        val repo = offlinePlayRepo()
        repo.cachedAuthData = authData()
        repo.dispensedAt = System.currentTimeMillis()
        return repo
    }

    @Test
    fun `withApi without a session returns null and never runs the block`() =
        runBlocking {
            val repo = offlinePlayRepo()
            var ran = false
            val result =
                repo.withApi {
                    ran = true
                    "value"
                }
            assertNull(result)
            assertTrue(!ran)
        }

    @Test
    fun `withApi returns the block result for a cached session`() =
        runBlocking {
            val repo = repoWithSession()
            val result = repo.withApi { "details-result" }
            assertEquals("details-result", result)
            assertEquals("anon@example.org", repo.cachedAuthData?.email)
        }

    @Test
    fun `withApi cycles a dead session and answers null when dispensing fails`() =
        runBlocking {
            val repo = repoWithSession()
            val result = repo.withApi<String> { throw IOException("connection reset") }
            assertNull(result)
            assertNull(repo.cachedAuthData, "dead session must be invalidated")
            assertTrue(
                repo.authState.value is PlayAuthState.Error,
                "auth state was ${repo.authState.value}",
            )
        }

    @Test
    fun `withApi cycles account on 429 and retries once, recording error if refused twice`() =
        runBlocking {
            var dispenses = 0
            val repo =
                PlayRepository(
                    context,
                    object : AnonymousAuthRepository() {
                        override suspend fun ensureAuthData(
                            deviceProps: Properties,
                            dispenserUrls: List<String>,
                        ): Result<PlayAuthData> {
                            dispenses++
                            return Result.success(authData(email = "anon-$dispenses@example.org"))
                        }
                    },
                )
            repo.cachedAuthData = authData(email = "anon-0@example.org")
            repo.dispensedAt = System.currentTimeMillis()

            // First call throws 429, cycles to anon-1, and succeeds on the retry.
            var calls = 0
            val recovered =
                repo.withApi {
                    calls++
                    if (calls == 1) throw PlayException.Unknown(429, "Too Many Requests")
                    "recovered"
                }
            assertEquals("recovered", recovered)
            assertEquals(2, calls)
            assertEquals(1, dispenses)
            assertEquals("anon-1@example.org", repo.cachedAuthData?.email)

            // Second call throws 429 twice: cycles once to anon-2, then surfaces user-facing rate-limit error.
            var doubleCalls = 0
            val failed =
                repo.withApi<String> {
                    doubleCalls++
                    throw PlayException.Unknown(429, "Too Many Requests")
                }
            assertNull(failed)
            assertEquals(2, doubleCalls)
            assertEquals(2, dispenses)
            val err = assertIs<PlayAuthState.Error>(repo.authState.value)
            assertEquals("too many requests — try again shortly", err.message)
        }

    @Test
    fun `withFreshApi answers null when no session can be dispensed`() =
        runBlocking {
            val repo = offlinePlayRepo()
            var ran = false
            val result =
                repo.withFreshApi {
                    ran = true
                    "value"
                }
            assertNull(result)
            assertTrue(!ran)
        }

    @Test
    fun `search dispenses a session when none is cached instead of silently finding nothing`() =
        runBlocking {
            var dispenseAttempts = 0
            val repo =
                PlayRepository(
                    context,
                    object : AnonymousAuthRepository() {
                        override suspend fun ensureAuthData(
                            deviceProps: Properties,
                            dispenserUrls: List<String>,
                        ): Result<PlayAuthData> {
                            dispenseAttempts++
                            return Result.failure(IOException("offline test double"))
                        }
                    },
                )
            assertTrue(repo.search("maps").isEmpty())
            assertEquals(1, dispenseAttempts, "search must try to establish a Play session")
            assertTrue(
                repo.authState.value is PlayAuthState.Error,
                "a failed dispense must surface as an error, was ${repo.authState.value}",
            )
        }

    @Test
    fun `detailsOrNull of no packages is an answered empty lookup`() =
        runBlocking {
            val repo = offlinePlayRepo()
            assertEquals(emptyList(), repo.detailsOrNull(emptyList()))
        }
}
