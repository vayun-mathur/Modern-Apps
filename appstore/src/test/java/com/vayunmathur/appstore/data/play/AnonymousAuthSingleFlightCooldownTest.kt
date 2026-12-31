package com.vayunmathur.appstore.data.play

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.Locale
import java.util.Properties
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Deterministic tests for [AnonymousAuthRepository] single-flight coalescing,
 * `Retry-After` handling, shared 429/5xx cooldowns, and [PlayRepository] session reuse.
 */
@RunWith(RobolectricTestRunner::class)
class AnonymousAuthSingleFlightCooldownTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun props(): Properties = DeviceInfoProvider.auroraProfile(context)

    private fun fakeAuthData(email: String): PlayAuthData =
        PlayAuthData.fromProperties(
            email = email,
            authToken = "auth-token",
            properties = props(),
            locale = Locale.US,
            isAnonymous = true,
            aasToken = "aas-token",
        )

    @BeforeTest
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `five concurrent ensureAuthData calls coalesce into a single dispenser request`() =
        runBlocking {
            val httpHits = AtomicInteger(0)
            server.createContext("/coalesce") { exchange ->
                val hit = httpHits.incrementAndGet()
                exchange.requestBody.readAllBytes()
                val bytes = """{"email": "anon-$hit@example.org", "authToken": "tok-$hit"}""".toByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }

            val builderEntered = CompletableDeferred<Unit>()
            val releaseBuilder = CompletableDeferred<Unit>()
            val clock = AtomicLong(BASE_TIME_MS)
            val repo =
                AnonymousAuthRepository(
                    authBuilder = { email, _, _ ->
                        builderEntered.complete(Unit)
                        releaseBuilder.await()
                        fakeAuthData(email)
                    },
                    nowMillis = { clock.get() },
                    delayMillis = {},
                    jitterMillis = { 0L },
                )

            val url = listOf("$baseUrl/coalesce")
            val leader = async(Dispatchers.Default) { repo.ensureAuthData(props(), url) }
            builderEntered.await()

            val followersStarted = AtomicInteger(0)
            val followers =
                List(4) {
                    async(Dispatchers.Default) {
                        followersStarted.incrementAndGet()
                        repo.ensureAuthData(props(), url)
                    }
                }
            while (followersStarted.get() < 4) {
                kotlinx.coroutines.yield()
            }
            // Give the 4 follower coroutines a slice to suspend on the in-flight deferred.
            kotlinx.coroutines.delay(50L)
            releaseBuilder.complete(Unit)

            val results = listOf(leader).plus(followers).awaitAll()
            assertEquals(1, httpHits.get(), "concurrent callers must share 1 HTTP dispenser call")
            val first = results.first().getOrThrow()
            assertEquals("anon-1@example.org", first.email)
            for (result in results) {
                assertSame(first, result.getOrThrow())
            }
        }

    @Test
    fun `429 and 502 failures enforce escalating shared cooldown and reset on recovery`() =
        runBlocking {
            val statusCode = AtomicInteger(429)
            val httpHits = AtomicInteger(0)
            server.createContext("/flaky") { exchange ->
                val hit = httpHits.incrementAndGet()
                exchange.requestBody.readAllBytes()
                val code = statusCode.get()
                if (code == 200) {
                    val bytes = """{"email": "recovered-$hit@example.org", "authToken": "tok-$hit"}""".toByteArray()
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                } else {
                    exchange.sendResponseHeaders(code, -1)
                    exchange.close()
                }
            }

            val clock = AtomicLong(BASE_TIME_MS)
            val recordedDelays = mutableListOf<Long>()
            val repo =
                AnonymousAuthRepository(
                    authBuilder = { email, _, _ -> fakeAuthData(email) },
                    nowMillis = { clock.get() },
                    delayMillis = { recordedDelays += it },
                    jitterMillis = { 0L },
                )
            val url = listOf("$baseUrl/flaky")

            // Failure #1: 429 across MAX_ATTEMPTS = 3 enters 15s cooldown.
            val firstFail = repo.ensureAuthData(props(), url)
            assertIs<AnonymousAuthRepository.AuthError.RateLimited>(firstFail.exceptionOrNull())
            assertEquals(3, httpHits.get())
            assertEquals(listOf(2_500L, 5_000L), recordedDelays)

            // Immediate retries inside the 15s window fast-fail with 0 extra HTTP calls.
            clock.set(BASE_TIME_MS + 14_999L)
            repeat(3) {
                val cached = repo.ensureAuthData(props(), url)
                assertIs<AnonymousAuthRepository.AuthError.RateLimited>(cached.exceptionOrNull())
            }
            assertEquals(3, httpHits.get(), "cooldown must prevent extra network calls")

            // Past 15s: failure #2 with 502 enters 30s escalating cooldown.
            clock.set(BASE_TIME_MS + 15_000L)
            statusCode.set(502)
            val secondFail = repo.ensureAuthData(props(), url)
            val err502 = assertIs<AnonymousAuthRepository.AuthError.Unknown>(secondFail.exceptionOrNull())
            assertEquals(502, err502.code)
            assertEquals(6, httpHits.get())

            clock.set(BASE_TIME_MS + 15_000L + 29_999L)
            val stillIn30s = repo.ensureAuthData(props(), url)
            val fastFail502 = assertIs<AnonymousAuthRepository.AuthError.Unknown>(stillIn30s.exceptionOrNull())
            assertEquals(502, fastFail502.code)
            assertEquals(6, httpHits.get(), "30s cooldown must prevent extra network calls")

            // Past 30s: recovery succeeds and resets cooldown immediately.
            clock.set(BASE_TIME_MS + 45_000L)
            statusCode.set(200)
            val recovered = repo.ensureAuthData(props(), url)
            assertTrue(recovered.isSuccess, "retry after cooldown should succeed: $recovered")
            assertEquals(7, httpHits.get())

            // Next 429 after recovery starts back at 15s (not 60s).
            statusCode.set(429)
            assertIs<AnonymousAuthRepository.AuthError.RateLimited>(repo.ensureAuthData(props(), url).exceptionOrNull())
            assertEquals(10, httpHits.get())
            clock.set(BASE_TIME_MS + 45_000L + 15_000L)
            statusCode.set(200)
            assertTrue(repo.ensureAuthData(props(), url).isSuccess)
            assertEquals(11, httpHits.get())
        }

    @Test
    fun `Retry-After over 10s stops internal retries early and clamps bounds`() =
        runBlocking {
            val retryAfterHeader = AtomicReference<String?>("45")
            val statusCode = AtomicInteger(429)
            val httpHits = AtomicInteger(0)
            server.createContext("/retry-after") { exchange ->
                httpHits.incrementAndGet()
                exchange.requestBody.readAllBytes()
                val code = statusCode.get()
                if (code == 200) {
                    val bytes = """{"email": "ok@example.org", "authToken": "tok-ok"}""".toByteArray()
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                } else {
                    retryAfterHeader.get()?.let { exchange.responseHeaders.add("Retry-After", it) }
                    exchange.sendResponseHeaders(code, -1)
                    exchange.close()
                }
            }

            val clock = AtomicLong(BASE_TIME_MS)
            val recordedDelays = mutableListOf<Long>()
            val repo =
                AnonymousAuthRepository(
                    authBuilder = { email, _, _ -> fakeAuthData(email) },
                    nowMillis = { clock.get() },
                    delayMillis = { recordedDelays += it },
                    jitterMillis = { 0L },
                )
            val url = listOf("$baseUrl/retry-after")

            // Verify clamping helper bounds (2s..120s).
            assertNull(repo.parseRetryAfterMs(null))
            assertNull(repo.parseRetryAfterMs("0"))
            assertEquals(2_000L, repo.parseRetryAfterMs("1"))
            assertEquals(45_000L, repo.parseRetryAfterMs("45"))
            assertEquals(120_000L, repo.parseRetryAfterMs("600"))

            // Retry-After: 45 (> 10s) must stop after 1 HTTP hit with 0 retry sleeps.
            val fail = repo.ensureAuthData(props(), url)
            assertIs<AnonymousAuthRepository.AuthError.RateLimited>(fail.exceptionOrNull())
            assertEquals(1, httpHits.get(), "Retry-After > 10s must stop retrying early")
            assertTrue(recordedDelays.isEmpty(), "must not sleep internally when stopping early")

            // Inside the 45s cooldown, calls fast-fail with 0 extra HTTP hits.
            clock.set(BASE_TIME_MS + 44_999L)
            assertIs<AnonymousAuthRepository.AuthError.RateLimited>(repo.ensureAuthData(props(), url).exceptionOrNull())
            assertEquals(1, httpHits.get())

            // At 45s, the retry proceeds and succeeds.
            clock.set(BASE_TIME_MS + 45_000L)
            statusCode.set(200)
            assertEquals("ok@example.org", repo.ensureAuthData(props(), url).getOrThrow().email)
            assertEquals(2, httpHits.get())
        }

    @Test
    fun `PlayRepository ensureAuth and restore reuse valid cached session without hitting dispenser`() =
        runBlocking {
            val dispenses = AtomicInteger(0)
            val clock = AtomicLong(BASE_TIME_MS)
            val anonRepo =
                object : AnonymousAuthRepository() {
                    override suspend fun ensureAuthData(
                        deviceProps: Properties,
                        dispenserUrls: List<String>,
                    ): Result<PlayAuthData> {
                        val n = dispenses.incrementAndGet()
                        return Result.success(fakeAuthData("session-$n@example.org"))
                    }
                }
            val playRepo = PlayRepository(context, anonRepo, nowMillis = { clock.get() })

            val first = playRepo.ensureAuth().getOrThrow()
            assertEquals(1, dispenses.get())

            // 1 hour later (well within 12h): ensureAuth and restore both reuse cached session.
            clock.addAndGet(60L * 60L * 1_000L)
            playRepo.restore()
            val second = playRepo.ensureAuth().getOrThrow()
            assertSame(first, second)
            assertEquals(1, dispenses.get(), "valid cached session must be reused without dispensing")
        }

    private companion object {
        const val BASE_TIME_MS = 1_700_000_000_000L
    }
}
