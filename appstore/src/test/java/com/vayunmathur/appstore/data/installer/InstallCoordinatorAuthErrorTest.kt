package com.vayunmathur.appstore.data.installer

import android.app.Application
import android.os.Looper
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.play.PlayDownloadResponse
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.play.ServerPlayClient
import com.vayunmathur.appstore.data.play.ServerPlayException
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
 * Regression tests: transient `api.maproj.org/api/play/` errors (429 with `Retry-After`,
 * 503 unavailable) must surface the human-readable error reason and real app name — never
 * `"mobile was blocked: download failed"`.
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

    private fun failingCoordinator(error: ServerPlayException): InstallCoordinator {
        val play =
            PlayRepository(
                app,
                object : ServerPlayClient(app) {
                    override suspend fun requestDownload(
                        packageName: String,
                        abi: String,
                        locale: String,
                    ): PlayDownloadResponse = throw error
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
    fun `rate limited proxy surfaces Retry-After reason and real app name`() =
        runBlocking {
            val expectedReason = ServerPlayClient.formatErrorMessage(429, 30_000L)
            val coordinator = failingCoordinator(ServerPlayException(429, 30_000L, expectedReason))
            val target =
                UnifiedApp(
                    packageName = "com.tracearr.mobile",
                    source = AppSource.PROPRIETARY,
                    name = "Tracearr",
                    versionCode = 12L,
                    apkUrl = null,
                )

            val outcome = coordinator.install(target)
            assertFalse(outcome.started)
            assertTrue(outcome.transientFailure)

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
    fun `503 proxy error surfaces human-readable reason instead of blocked`() =
        runBlocking {
            val expectedReason = ServerPlayClient.formatErrorMessage(503, 0L)
            val coordinator = failingCoordinator(ServerPlayException(503, 0L, expectedReason))
            val target =
                UnifiedApp(
                    packageName = "com.tracearr.mobile",
                    source = AppSource.PROPRIETARY,
                    name = "Tracearr",
                    versionCode = 12L,
                    apkUrl = null,
                )

            val outcome = coordinator.install(target)
            assertFalse(outcome.started)
            assertTrue(outcome.transientFailure)

            val stage = assertIs<InstallStage.Failed>(coordinator.stages.value[target.packageName])
            assertEquals(expectedReason, stage.reason)

            val message = formatInstallOutcomeMessage(app, target, outcome)
            assertTrue(message.contains("Tracearr"), "message was: $message")
            assertTrue(message.contains(expectedReason), "message was: $message")
            assertFalse(message.contains("was blocked"), "must not say 'was blocked': $message")
            assertFalse(message.contains("download failed"), "must not say 'download failed': $message")
        }

    @Test
    fun `genuine verification rejection still reports install blocked`() {
        val target =
            UnifiedApp(
                packageName = "com.tracearr.mobile",
                source = AppSource.PROPRIETARY,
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
            object : PlayRepository(app) {
                override suspend fun details(packageName: String): UnifiedApp? = null
            }
        // Not closed: viewModelScope keeps collecting Room flows; the in-memory DB dies with the sandbox.
        val vmDb =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        val vm = AppStoreViewModel(app, vmDb, playOverride = offlinePlay)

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

        vm.searchResultsFlow.value =
            listOf(
                UnifiedApp(
                    packageName = "com.tracearr.mobile",
                    source = AppSource.PROPRIETARY,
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
