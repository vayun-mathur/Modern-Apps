package com.vayunmathur.appstore.data

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.accrescent.AccrescentRepository
import com.vayunmathur.appstore.data.installer.InstallCoordinator
import com.vayunmathur.appstore.data.installer.InstallEvents
import com.vayunmathur.appstore.data.installer.InstallResult
import com.vayunmathur.appstore.data.installer.InstallStage
import com.vayunmathur.appstore.data.installer.SessionInstaller
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.security.VerificationResult
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.syncReportMessage
import com.vayunmathur.appstore.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.appstore.ApkHash
import com.vayunmathur.library.wearlink.appstore.ApkOffer
import com.vayunmathur.library.wearlink.appstore.WatchAppEvent
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Focused regressions for external-link validation, cache path-traversal guards,
 * wear stream size enforcement, split-flag round-trip, and sync report messages.
 */
@RunWith(RobolectricTestRunner::class)
class AppstoreRegressionTest {

    @Test
    fun `external links strip fragments and reject path traversal package ids`() {
        assertEquals(
            "com.example.app",
            ExternalLinks.parseExternalPackage("https://play.google.com/store/apps/details?id=com.example.app#reviews"),
        )
        assertEquals(
            "com.example.app",
            ExternalLinks.parseExternalPackage("market://details?id=com.example.app#top"),
        )
        assertNull(ExternalLinks.parseExternalPackage("market://details?id=../../databases/appstore-db"))
        assertNull(ExternalLinks.parseExternalPackage("https://f-droid.org/packages/.."))
        assertNull(ExternalLinks.parseExternalPackage("https://accrescent.app/app/.."))
    }

    @Test
    fun `download cache rejects traversal package names`() {
        val dir = Files.createTempDirectory("dlcache-sec").toFile()
        try {
            assertFailsWith<IllegalArgumentException> { DownloadCache.apkName("../escape") }
            assertFailsWith<IllegalArgumentException> { DownloadCache.splitApkName("a/b", 0) }
            assertFailsWith<IllegalArgumentException> { DownloadCache.playDir(dir, "../../db", 1L) }

            val sibling = File(dir, "keep.txt").apply { writeText("keep") }
            DownloadCache.deletePlayDownloads(dir, "../..")
            assertTrue(sibling.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `wear stream sink rejects bytes exceeding announced offer size`() {
        val dir = Files.createTempDirectory("wear-oversize").toFile()
        try {
            val store = WearStore(dir, { 0L }, {})
            val pkg = "com.example.oversize"
            val payload = ByteArray(16) { 7 }
            val offer = ApkOffer(
                packageName = pkg,
                name = "Oversize",
                versionCode = 1L,
                sizeBytes = payload.size.toLong(),
                sha256 = ApkHash.sha256Hex(payload.inputStream()),
            )
            var failure: String? = null
            store.noteOffer(offer)
            store.applyEvent(pkg, WatchAppEvent.ReceiveStarted)
            val sink = WearLinkBridge.ApkStreamSink(
                store = store,
                packageName = pkg,
                offer = offer,
                onFailure = { _, _, msg -> failure = msg },
                onPublishState = {},
            )
            assertFailsWith<IOException> {
                sink.write(ByteArray(payload.size + 1) { 7 }, 0L)
            }
            sink.close(verified = true)
            assertTrue(failure != null && failure!!.contains("exceeded"), "failure was $failure")
            assertFalse(store.apkFile(pkg).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `cached app entity preserves containsSplit when splitFiles are present`() {
        val app = UnifiedApp(
            packageName = "com.example.splitflag",
            source = AppSource.PROPRIETARY,
            name = "Split Flag",
            containsSplit = true,
            splitFiles = listOf(SplitFile("config.arm64.apk", "https://example.org/c.apk", "ab".repeat(32), 10L)),
        )
        val restored = app.toEntity().toUnifiedApp()
        assertTrue(restored.containsSplit)
    }

    @Test
    fun `sync report message blames the enabled failed source rather than disabled fdroid`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        FDroidRepository.downloadOverride = { url, _ -> throw IOException("offline $url") }
        try {
            val vm = AppStoreViewModel(app, db)
            val enabled = setOf(AppSource.MODERN_APPS, AppSource.PROPRIETARY)
            val report = SyncReport(
                fdroidCount = null,
                modernCount = null,
                proprietaryCount = 5,
                izzyCount = null,
                skipped = setOf(AppSource.FDROID, AppSource.IZZY),
            )
            assertEquals(
                app.getString(R.string.sync_failed_modern_apps),
                vm.syncReportMessage(report, enabled),
            )
        } finally {
            FDroidRepository.downloadOverride = null
            db.close()
        }
    }

    @Test
    fun `install coordinator clears stage if terminal result arrives before installing stage`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val coordinator = InstallCoordinator(
                context = app,
                db = db,
                play = PlayRepository(app),
                accrescent = AccrescentRepository(app, db),
                scope = scope,
                ownSigningCertificates = { emptySet() },
            )
            // Simulate InstallStatusReceiver delivering a terminal result while
            // InstallCoordinator is still in Verifying (before finishInstall sets Installing).
            val pkg = "com.example.fast"
            coordinator.stage(pkg, InstallStage.Verifying)
            InstallEvents.publish(InstallResult(pkg, success = true))
            coordinator.finishInstall(
                pkg,
                SessionInstaller.Outcome(started = true, VerificationResult.Verified("ok")),
            )
            assertNull(coordinator.stages.value[pkg])
            assertFalse(coordinator.isBusy(pkg))
        } finally {
            scope.cancel()
            db.close()
        }
    }
}
