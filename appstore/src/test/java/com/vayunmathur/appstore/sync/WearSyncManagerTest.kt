package com.vayunmathur.appstore.sync

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.security.InstallRequirement
import com.vayunmathur.appstore.data.security.VerificationResult
import com.vayunmathur.library.wearlink.appstore.ApkHash
import com.vayunmathur.library.wearlink.appstore.PhoneWearState
import com.vayunmathur.library.wearlink.appstore.WatchAppEntry
import com.vayunmathur.library.wearlink.appstore.WatchState
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WearSyncManagerTest {

    private fun testApp(
        pkg: String = "com.example.watch",
        source: AppSource = AppSource.MODERN_APPS,
        versionCode: Long = 5L,
        sizeBytes: Long = 0L,
        apkSha256: String? = null,
        expectedSigners: List<String> = emptyList(),
    ) = UnifiedApp(
        packageName = pkg,
        source = source,
        name = "Watch App",
        versionCode = versionCode,
        sizeBytes = sizeBytes,
        apkUrl = "https://example.invalid/$pkg.apk",
        apkSha256 = apkSha256,
        expectedSigners = expectedSigners,
    )

    @Test
    fun `stageApk downloads via tmp, checks size, and enforces source-specific InstallVerifier`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val payload = "signed-apk-content".toByteArray()
        val sha = ApkHash.sha256Hex(payload.inputStream())
        val pkg = "com.example.verified"
        val wearDir = File(app.cacheDir, "wear").apply { deleteRecursively() }

        var capturedRequirement: InstallRequirement? = null
        var downloadTargetWasTmp = false
        val manager = WearSyncManager(
            context = app,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            ownSigningCertificates = { setOf("own-cert-sha256") },
            downloader = { _, dest ->
                downloadTargetWasTmp = dest.name.endsWith(".tmp")
                dest.writeBytes(payload)
            },
            verifyApk = { _, req ->
                capturedRequirement = req
                VerificationResult.Verified("ok")
            },
        )

        val staged = manager.stageApk(
            testApp(
                pkg = pkg,
                source = AppSource.MODERN_APPS,
                sizeBytes = payload.size.toLong(),
                apkSha256 = sha,
            ),
        )
        assertTrue(downloadTargetWasTmp)
        assertEquals("$pkg.apk", staged.name)
        assertTrue(staged.isFile)
        assertFalse(File(wearDir, "$pkg.apk.tmp").exists())
        assertNotNull(capturedRequirement)
        assertEquals(pkg, capturedRequirement!!.expectedPackage)
        assertEquals(setOf("own-cert-sha256"), capturedRequirement!!.requiredSigners)
        assertEquals(mapOf("$pkg.apk" to sha), capturedRequirement!!.expectedSha256)
        assertFalse(capturedRequirement!!.requireTvCompatible)
    }

    @Test
    fun `stageApk deletes staged apk when InstallVerifier rejects it`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pkg = "com.example.badsigner"
        val payload = "bad-signer-apk".toByteArray()
        val manager = WearSyncManager(
            context = app,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            ownSigningCertificates = { setOf("own-cert") },
            downloader = { _, dest -> dest.writeBytes(payload) },
            verifyApk = { _, _ -> VerificationResult.Rejected("wrong signing key") },
        )

        assertFailsWith<SecurityException> {
            manager.stageApk(
                testApp(
                    pkg = pkg,
                    source = AppSource.FDROID,
                    expectedSigners = listOf("expected-fdroid-key"),
                ),
            )
        }
        val wearDir = File(app.cacheDir, "wear")
        assertFalse(File(wearDir, "$pkg.apk").exists())
        assertFalse(File(wearDir, "$pkg.apk.tmp").exists())
    }

    @Test
    fun `stageApk deletes tmp on size mismatch and never reuses stale cache when apkSha256 is null`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pkg = "com.example.nullhash"
        val wearDir = File(app.cacheDir, "wear").apply { mkdirs() }
        val staleTarget = File(wearDir, "$pkg.apk").apply { writeBytes("stale-v1".toByteArray()) }

        var downloadCount = 0
        val manager = WearSyncManager(
            context = app,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            ownSigningCertificates = { setOf("own") },
            downloader = { _, dest ->
                downloadCount++
                dest.writeBytes("fresh-v2-bytes".toByteArray())
            },
            verifyApk = { _, _ -> VerificationResult.Verified("ok") },
        )

        // apkSha256 == null must NOT reuse staleTarget.
        val staged = manager.stageApk(testApp(pkg = pkg, apkSha256 = null, sizeBytes = 0L))
        assertEquals(1, downloadCount)
        assertEquals("fresh-v2-bytes", staged.readText())

        // Size mismatch deletes .tmp and throws IOException.
        assertFailsWith<IOException> {
            manager.stageApk(testApp(pkg = "com.example.trunc", sizeBytes = 999L))
        }
        assertFalse(File(wearDir, "com.example.trunc.apk.tmp").exists())
        assertFalse(File(wearDir, "com.example.trunc.apk").exists())
        assertTrue(staleTarget.isFile)
    }

    @Test
    fun `empty catalog does not wipe synced snapshot and sendToWatch records catalog version`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = WearSyncManager(
            context = app,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        )
        val homeApp = testApp(pkg = "com.example.home", versionCode = 3L)
        manager.syncCatalog(listOf(homeApp))
        assertEquals(listOf(homeApp), manager.lastSyncedCatalog())

        // Empty emission (e.g. startup before load finishes) must be ignored.
        manager.syncCatalog(emptyList())
        assertEquals(listOf(homeApp), manager.lastSyncedCatalog())

        // sendToWatch records versionCode even for non-Home apps, and later catalog sync preserves it.
        val nonHomeApp = testApp(pkg = "com.example.searchonly", versionCode = 12L)
        manager.sendToWatch(nonHomeApp)
        assertEquals(12L, manager.catalogVersionOf(nonHomeApp.packageName))
        manager.syncCatalog(listOf(homeApp))
        assertEquals(12L, manager.catalogVersionOf(nonHomeApp.packageName))

        // Reconciling a non-Home app that is not in catalogVersions still reports INSTALLED.
        manager.reconcile(
            WatchState(
                listOf(
                    WatchAppEntry(
                        packageName = "com.example.unknowncatalog",
                        downloadedVersionCode = 8L,
                        installedVersionCode = 8L,
                        installPending = false,
                    ),
                ),
            ),
        )
        assertEquals(PhoneWearState.INSTALLED, manager.states.value["com.example.unknowncatalog"])
    }

    @Test
    fun `send to watch resolves the watch variant for our own apps`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val variant = testApp(pkg = "com.example.watch", versionCode = 5L)
            .copy(apkUrl = "https://example.invalid/watch-variant.apk", sizeBytes = 123L)
        val manager = WearSyncManager(
            context = app,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            watchVariantLookup = { variant },
        )
        assertEquals(variant, manager.resolveWatchVariant(testApp(pkg = "com.example.watch")))
    }

    @Test
    fun `send to watch keeps catalog build when no variant and for other sources`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = WearSyncManager(
            context = app,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            watchVariantLookup = { null },
        )
        val own = testApp(pkg = "com.example.watch")
        assertEquals(own, manager.resolveWatchVariant(own))
        val thirdParty = testApp(pkg = "com.example.other", source = AppSource.FDROID)
        assertEquals(thirdParty, manager.resolveWatchVariant(thirdParty))
    }
}
