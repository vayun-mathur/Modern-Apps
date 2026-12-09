package com.vayunmathur.appstore.data

import com.vayunmathur.library.wearlink.appstore.ApkOffer
import com.vayunmathur.library.wearlink.appstore.WatchAppEvent
import com.vayunmathur.library.wearlink.appstore.WatchAppPhase
import com.vayunmathur.library.wearlink.appstore.WearCatalog
import com.vayunmathur.library.wearlink.appstore.WearCatalogApp
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearStoreTest {

    @Test
    fun `watch app updates are not blocked as installed when newer version exists`() {
        val dir = Files.createTempDirectory("wear-store-update").toFile()
        try {
            var installedVersion = 1L
            val store = WearStore(
                filesDir = dir,
                installedVersionProvider = { installedVersion },
                onPublishWatchState = {},
            )
            val pkg = "com.example.watchapp"
            store.setCatalog(WearCatalog(listOf(WearCatalogApp(pkg, "Watch App", "1.0", versionCode = 1L))))
            assertEquals(WatchAppPhase.INSTALLED, store.phaseOf(pkg))

            // Catalog advances to v2 while v1 is installed.
            store.applyEvent(pkg, WatchAppEvent.InstallFinished(installed = true))
            store.setCatalog(WearCatalog(listOf(WearCatalogApp(pkg, "Watch App", "2.0", versionCode = 2L))))
            assertEquals(WatchAppPhase.LISTED, store.phaseOf(pkg))

            // Phone streams v2 offer.
            store.noteOffer(ApkOffer(pkg, "Watch App", versionCode = 2L, sizeBytes = 10L, sha256 = "aa"))
            store.applyEvent(pkg, WatchAppEvent.ReceiveStarted)
            assertEquals(WatchAppPhase.RECEIVING, store.phaseOf(pkg))

            // Verified v2 APK lands on disk -> READY_TO_INSTALL, not INSTALLED.
            store.apkFile(pkg).writeBytes("apk-v2-bytes".toByteArray())
            store.recordVerifiedDownload(pkg, 2L)
            store.clearOffer(pkg)
            assertEquals(WatchAppPhase.READY_TO_INSTALL, store.phaseOf(pkg))

            // User taps install -> INSTALLING, failure -> INSTALL_FAILED (still not blocked as INSTALLED).
            store.applyEvent(pkg, WatchAppEvent.InstallTapped)
            assertEquals(WatchAppPhase.INSTALLING, store.phaseOf(pkg))
            store.applyEvent(pkg, WatchAppEvent.InstallFinished(installed = false))
            assertEquals(WatchAppPhase.INSTALL_FAILED, store.phaseOf(pkg))

            // Once PackageManager reports v2 installed, phase becomes INSTALLED.
            installedVersion = 2L
            assertEquals(WatchAppPhase.INSTALLED, store.phaseOf(pkg))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `downloaded version persists verified offer versionCode and never fabricates catalog version`() {
        val dir = Files.createTempDirectory("wear-store-version").toFile()
        try {
            val pkg = "com.example.ver"
            val store = WearStore(dir, { 0L }, {})
            store.setCatalog(WearCatalog(listOf(WearCatalogApp(pkg, "Ver", "9.9", versionCode = 99L))))
            store.apkFile(pkg).writeBytes("verified-v42".toByteArray())
            store.recordVerifiedDownload(pkg, 42L)

            // Must report the actual verified APK version (42), not the catalog's 99.
            assertEquals(42L, store.downloadedVersionOf(pkg))

            // Reload from disk in a brand-new WearStore instance.
            val reloaded = WearStore(dir, { 0L }, {})
            assertEquals(42L, reloaded.downloadedVersionOf(pkg))
            assertEquals(42L, reloaded.watchState().apps.first { it.packageName == pkg }.downloadedVersionCode)

            // Deleting APK clears both file and version metadata.
            reloaded.clearDownloadedApk(pkg)
            assertFalse(reloaded.apkFile(pkg).exists())
            assertEquals(0L, reloaded.downloadedVersionOf(pkg))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `reconcileInstallingSessions unsticks sessions missing from packageInstaller`() {
        val dir = Files.createTempDirectory("wear-store-reconcile").toFile()
        try {
            val installed = mutableMapOf<String, Long>()
            val store = WearStore(dir, { pkg -> installed[pkg] ?: 0L }, {})

            val stuckPkg = "com.example.stuck"
            val activePkg = "com.example.active"
            val completedPkg = "com.example.completed"

            for (pkg in listOf(stuckPkg, activePkg, completedPkg)) {
                store.apkFile(pkg).writeBytes("apk".toByteArray())
                store.recordVerifiedDownload(pkg, 5L)
                store.applyEvent(pkg, WatchAppEvent.InstallTapped)
                assertEquals(WatchAppPhase.INSTALLING, store.phaseOf(pkg))
            }
            installed[completedPkg] = 5L

            store.reconcileInstallingSessions(setOf(activePkg))

            assertEquals(WatchAppPhase.INSTALL_FAILED, store.phaseOf(stuckPkg))
            assertEquals(WatchAppPhase.INSTALLING, store.phaseOf(activePkg))
            assertEquals(WatchAppPhase.INSTALLED, store.phaseOf(completedPkg))
            assertFalse(store.apkFile(completedPkg).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `concurrent persistence writes stay atomic and leave valid json`() {
        val dir = Files.createTempDirectory("wear-store-atomic").toFile()
        try {
            val store = WearStore(dir, { 0L }, {})
            val pool = Executors.newFixedThreadPool(4)
            val latch = CountDownLatch(4)
            repeat(4) { worker ->
                pool.execute {
                    try {
                        repeat(25) { i ->
                            val pkg = "com.example.p${worker}_$i"
                            store.apkFile(pkg).writeBytes("bytes-$worker-$i".toByteArray())
                            store.recordVerifiedDownload(pkg, (i + 1).toLong())
                            store.applyEvent(pkg, WatchAppEvent.InstallTapped)
                        }
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS))
            pool.shutdownNow()

            // No leftover .tmp files and a fresh store parses all persisted JSON cleanly.
            val leftoverTmp = dir.listFiles { f -> f.name.endsWith(".tmp") }.orEmpty()
            assertEquals(0, leftoverTmp.size)
            val reloaded = WearStore(dir, { 0L }, {})
            assertEquals(100, reloaded.phases.value.size)
            assertEquals(WatchAppPhase.INSTALLING, reloaded.phases.value["com.example.p0_0"])
            assertEquals(1L, reloaded.downloadedVersionOf("com.example.p0_0"))
            assertTrue(File(dir, "wear-phases.json").isFile)
            assertTrue(File(dir, "wear-downloaded.json").isFile)
        } finally {
            dir.deleteRecursively()
        }
    }
}
