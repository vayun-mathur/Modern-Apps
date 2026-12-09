package com.vayunmathur.appstore.platform

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.WearStore
import com.vayunmathur.library.wearlink.appstore.InstallResult
import com.vayunmathur.library.wearlink.appstore.WatchAppEvent
import com.vayunmathur.library.wearlink.appstore.WatchAppPhase
import com.vayunmathur.library.wearlink.appstore.WearCatalog
import com.vayunmathur.library.wearlink.appstore.WearCatalogApp
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class WearInstallerAndReceiverTest {

    @Test
    fun `installer transitions to INSTALL_FAILED when apk file is missing or empty`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = Files.createTempDirectory("wear-installer-missing").toFile()
        try {
            val store = WearStore(dir, { 0L }, {})
            val pkg = "com.example.missing"
            store.applyEvent(pkg, WatchAppEvent.ReceiveStarted)
            store.applyEvent(pkg, WatchAppEvent.ReceiveFinished(verified = true))
            assertEquals(WatchAppPhase.READY_TO_INSTALL, store.phaseOf(pkg))

            val started = WearInstaller.install(app, pkg, File(dir, "does-not-exist.apk"), store)
            assertFalse(started)
            assertEquals(WatchAppPhase.INSTALL_FAILED, store.phaseOf(pkg))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `receiver deletes verified apk on STATUS_SUCCESS and reports installed version`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = Files.createTempDirectory("wear-receiver-success").toFile()
        try {
            var installedVersion = 0L
            var published = 0
            val store = WearStore(dir, { installedVersion }, { published++ })
            val pkg = "com.example.installed"
            store.apkFile(pkg).writeBytes("verified-apk".toByteArray())
            store.recordVerifiedDownload(pkg, 15L)
            store.applyEvent(pkg, WatchAppEvent.InstallTapped)
            assertTrue(store.apkFile(pkg).isFile)
            assertEquals(15L, store.downloadedVersionOf(pkg))

            installedVersion = 15L
            var reported: InstallResult? = null
            val intent = Intent(InstallResultReceiver.ACTION_INSTALL_RESULT).apply {
                putExtra(InstallResultReceiver.EXTRA_PACKAGE, pkg)
                putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)
            }
            InstallResultReceiver().handleIntent(
                context = app,
                intent = intent,
                store = store,
                isForeground = { true },
                onReport = { reported = it },
            )

            assertFalse(store.apkFile(pkg).exists())
            assertEquals(0L, store.downloadedVersionOf(pkg))
            assertEquals(WatchAppPhase.INSTALLED, store.phaseOf(pkg))
            assertEquals(1, published)
            assertNotNull(reported)
            assertTrue(reported!!.installed)
            assertEquals(15L, reported!!.versionCode)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `receiver posts confirmation notification when backgrounded on STATUS_PENDING_USER_ACTION`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = Files.createTempDirectory("wear-receiver-bal").toFile()
        try {
            val store = WearStore(dir, { 0L }, {})
            val pkg = "com.example.bal"
            store.setCatalog(WearCatalog(listOf(WearCatalogApp(pkg, "BAL App", "1.0", 2L))))
            Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            val nm = app.getSystemService(NotificationManager::class.java)
            val shadowNm = Shadows.shadowOf(nm)

            val confirmIntent = Intent("com.android.packageinstaller.CONFIRM_TEST")
            val broadcast = Intent(InstallResultReceiver.ACTION_INSTALL_RESULT).apply {
                putExtra(InstallResultReceiver.EXTRA_PACKAGE, pkg)
                putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
                putExtra(Intent.EXTRA_INTENT, confirmIntent)
            }

            // Backgrounded: must post a notification instead of silently dropping under BAL.
            InstallResultReceiver().handleIntent(
                context = app,
                intent = broadcast,
                store = store,
                isForeground = { false },
                onReport = {},
            )
            assertEquals(1, shadowNm.allNotifications.size)
            assertNull(Shadows.shadowOf(app).nextStartedActivity)

            // Foregrounded: starts the confirmation intent directly.
            InstallResultReceiver().handleIntent(
                context = app,
                intent = broadcast,
                store = store,
                isForeground = { true },
                onReport = {},
            )
            val launched = Shadows.shadowOf(app).nextStartedActivity
            assertEquals("com.android.packageinstaller.CONFIRM_TEST", launched?.action)
        } finally {
            dir.deleteRecursively()
        }
    }
}
