package com.vayunmathur.appstore.data.installer

import android.app.Application
import android.os.Looper
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.play.AnonymousAuthRepository
import com.vayunmathur.appstore.data.play.PlayAuthData
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.security.VerificationResult
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.formatInstallOutcomeMessage
import com.vayunmathur.appstore.platform.loadDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.Properties
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Regression tests for rageshake 6b35b382 / #1048: transient Play dispenser errors
 * (`RateLimited`, `Unknown(502)`) must surface the human-readable dispenser error reason
 * and real app name (or full package ID when unknown) — never `"mobile was blocked: download failed"`.
 */
@RunWith(RobolectricTestRunner::class)
class InstallCoordinatorAuthErrorTest {
    private lateinit var app: Application
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope

    @BeforeTest
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        scope = CoroutineScope(Dispatchers.Unconfined)
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun failingCoordinator(error: Throwable): InstallCoordinator {
        val play =
            PlayRepository(
                app,
                object : AnonymousAuthRepository() {
                    override suspend fun ensureAuthData(
                        deviceProps: Properties,
                        dispenserUrls: List<String>,
                    ): Result<PlayAuthData> = Result.failure(error)
                },
            )
        return InstallCoordinator(
            context = app,
            db = db,
            play = play,
            scope = scope,
            ownSigningCertificates = { emptySet() },
        )
    }

    @Test
    fun `rate limited Play dispenser surfaces clear reason and real app name`() =
        runBlocking {
            val coordinator = failingCoordinator(AnonymousAuthRepository.AuthError.RateLimited)
            val target =
                UnifiedApp(
                    packageName = "com.tracearr.mobile",
                    source = AppSource.PLAYSTORE,
                    name = "Tracearr",
                    versionCode = 12L,
                )

            val outcome = coordinator.install(target)
            assertFalse(outcome.started)
            assertTrue(outcome.transientFailure)

            val expectedReason = AnonymousAuthRepository.errorMessage(AnonymousAuthRepository.AuthError.RateLimited)
            val stage = assertIs<InstallStage.Failed>(coordinator.stages.value[target.packageName])
            assertEquals(expectedReason, stage.reason)

            val message = formatInstallOutcomeMessage(app, target, outcome)
            assertTrue(message.contains("Tracearr"), "message was: $message")
            assertTrue(message.contains(expectedReason), "message was: $message")
            assertFalse(message.contains("was blocked"), "must not say 'was blocked': $message")
            assertFalse(message.contains("download failed"), "must not say 'download failed': $message")
            assertFalse(message.contains("mobile"), "must not truncate package to 'mobile': $message")
        }

    @Test
    fun `502 Play dispenser error surfaces dispenser status instead of blocked`() =
        runBlocking {
            val err502 = AnonymousAuthRepository.AuthError.Unknown(502, "<html>Bad Gateway</html>")
            val coordinator = failingCoordinator(err502)
            val target =
                UnifiedApp(
                    packageName = "com.tracearr.mobile",
                    source = AppSource.PLAYSTORE,
                    name = "Tracearr",
                    versionCode = 12L,
                )

            val outcome = coordinator.install(target)
            assertFalse(outcome.started)
            assertTrue(outcome.transientFailure)

            val expectedReason = AnonymousAuthRepository.errorMessage(err502)
            assertEquals("Dispenser error 502", expectedReason)
            val stage = assertIs<InstallStage.Failed>(coordinator.stages.value[target.packageName])
            assertEquals(expectedReason, stage.reason)

            val message = formatInstallOutcomeMessage(app, target, outcome)
            assertTrue(message.contains("Tracearr"), "message was: $message")
            assertTrue(message.contains("Dispenser error 502"), "message was: $message")
            assertFalse(message.contains("was blocked"), "must not say 'was blocked': $message")
            assertFalse(message.contains("download failed"), "must not say 'download failed': $message")
        }

    @Test
    fun `genuine verification rejection still reports install blocked`() {
        val target =
            UnifiedApp(
                packageName = "com.tracearr.mobile",
                source = AppSource.PLAYSTORE,
                name = "Tracearr",
            )
        val outcome =
            SessionInstaller.Outcome(
                started = false,
                verification = VerificationResult.Rejected("Signing key mismatch"),
                transientFailure = false,
            )
        val message = formatInstallOutcomeMessage(app, target, outcome)
        assertEquals("Tracearr was blocked: Signing key mismatch", message)
    }

    @Test
    fun `loadDetail preserves known display name or full package id instead of truncating to mobile`() {
        val offlinePlay =
            PlayRepository(
                app,
                object : AnonymousAuthRepository() {
                    override suspend fun ensureAuthData(
                        deviceProps: Properties,
                        dispenserUrls: List<String>,
                    ): Result<PlayAuthData> = Result.failure(AnonymousAuthRepository.AuthError.RateLimited)
                },
            )
        // Not closed: viewModelScope keeps collecting Room flows; the in-memory DB dies with the sandbox.
        val vmDb =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        val vm = AppStoreViewModel(app, vmDb, playOverride = offlinePlay)

        // Unknown package without display name keeps full package ID, never "mobile".
        vm.loadDetail("com.tracearr.mobile")
        pumpUntil("unknown package detail") {
            vm.detail.value.app
                ?.packageName == "com.tracearr.mobile" &&
                !vm.detail.value.isLoadingDetails
        }
        assertEquals(
            "com.tracearr.mobile",
            vm.detail.value.app
                ?.name,
        )

        // Known listing from search preserves the real display name even when Play fails.
        vm.searchResultsFlow.value =
            listOf(
                UnifiedApp(
                    packageName = "com.tracearr.mobile",
                    source = AppSource.PLAYSTORE,
                    name = "Tracearr",
                ),
            )
        vm.loadDetail("com.tracearr.mobile")
        pumpUntil("known display name detail") {
            vm.detail.value.app
                ?.name == "Tracearr" &&
                !vm.detail.value.isLoadingDetails
        }
        assertEquals(
            "Tracearr",
            vm.detail.value.app
                ?.name,
        )
    }

    private fun pumpUntil(
        description: String,
        condition: () -> Boolean,
    ) {
        var steps = 0
        while (true) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(100L, TimeUnit.MILLISECONDS)
            if (condition()) return
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10L))
            if (++steps >= MAX_PUMP_STEPS) {
                throw AssertionError("timed out waiting for: $description")
            }
        }
    }

    private companion object {
        const val MAX_PUMP_STEPS = 2_000
    }
}
