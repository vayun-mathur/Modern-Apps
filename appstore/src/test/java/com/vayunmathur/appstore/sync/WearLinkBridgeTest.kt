package com.vayunmathur.appstore.sync

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.WearStore
import com.vayunmathur.library.wearlink.appstore.ApkHash
import com.vayunmathur.library.wearlink.appstore.ApkOffer
import com.vayunmathur.library.wearlink.appstore.WatchAppEvent
import com.vayunmathur.library.wearlink.appstore.WatchAppPhase
import com.vayunmathur.library.wearlink.appstore.WearCatalog
import com.vayunmathur.library.wearlink.appstore.WearCatalogApp
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class WearLinkBridgeTest {

    @Test
    fun `stream sink truncates stale partial on retry and verifies on-disk hash`() {
        val dir = Files.createTempDirectory("wear-sink-retry").toFile()
        try {
            val store = WearStore(dir, { 0L }, {})
            val pkg = "com.example.retry"
            val payload = "fresh-complete-apk-payload".toByteArray()
            val expectedHash = ApkHash.sha256Hex(payload.inputStream())
            val offer = ApkOffer(pkg, "Retry", versionCode = 11L, sizeBytes = payload.size.toLong(), sha256 = expectedHash)

            // Simulate a leftover partial file from a previous interrupted transfer.
            val stalePartial = File(store.apkFile(pkg).parentFile, "$pkg.partial")
            stalePartial.writeBytes("stale-garbage-prefix".toByteArray())

            var failureReported: String? = null
            var published = 0
            store.noteOffer(offer)
            store.applyEvent(pkg, WatchAppEvent.ReceiveStarted)
            val sink = WearLinkBridge.ApkStreamSink(
                store = store,
                packageName = pkg,
                offer = offer,
                onFailure = { _, _, msg -> failureReported = msg },
                onPublishState = { published++ },
            )

            // Must never advertise a non-zero resumeOffset or prefix stream.
            assertEquals(0L, sink.resumeOffset)
            assertNull(sink.prefixStream())

            sink.write(payload.copyOfRange(0, 10), 0L)
            sink.write(payload.copyOfRange(10, payload.size), 10L)
            sink.close(verified = true)

            assertNull(failureReported)
            assertEquals(1, published)
            assertTrue(store.apkFile(pkg).isFile)
            assertContentEquals(payload, store.apkFile(pkg).readBytes())
            assertFalse(stalePartial.exists())
            assertEquals(WatchAppPhase.READY_TO_INSTALL, store.phaseOf(pkg))
            assertEquals(11L, store.downloadedVersionOf(pkg))
            assertNull(store.offerFor(pkg))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stream sink rejects tampered on-disk bytes even when close verified flag is true`() {
        val dir = Files.createTempDirectory("wear-sink-corrupt").toFile()
        try {
            val store = WearStore(dir, { 0L }, {})
            val pkg = "com.example.corrupt"
            val expectedBytes = "expected-apk-bytes".toByteArray()
            val offer = ApkOffer(
                pkg,
                "Corrupt",
                versionCode = 3L,
                sizeBytes = expectedBytes.size.toLong(),
                sha256 = ApkHash.sha256Hex(expectedBytes.inputStream()),
            )

            var failureReported: String? = null
            store.noteOffer(offer)
            store.applyEvent(pkg, WatchAppEvent.ReceiveStarted)
            val sink = WearLinkBridge.ApkStreamSink(
                store = store,
                packageName = pkg,
                offer = offer,
                onFailure = { _, _, msg -> failureReported = msg },
                onPublishState = {},
            )

            // Write tampered bytes of identical length; conduit passes verified=true.
            sink.write("tampered-apk-bytes".toByteArray(), 0L)
            sink.close(verified = true)

            assertTrue(failureReported != null)
            assertFalse(store.apkFile(pkg).exists())
            assertFalse(sink.partial.exists())
            assertEquals(WatchAppPhase.REJECTED, store.phaseOf(pkg))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stream sink records write IOException and fails cleanly on close`() {
        val dir = Files.createTempDirectory("wear-sink-ioerr").toFile()
        try {
            val store = WearStore(dir, { 0L }, {})
            val pkg = "com.example.ioerr"
            val payload = "hello".toByteArray()
            val offer = ApkOffer(
                pkg,
                "IoErr",
                versionCode = 2L,
                sizeBytes = payload.size.toLong(),
                sha256 = ApkHash.sha256Hex(payload.inputStream()),
            )
            var failureReported: String? = null
            store.noteOffer(offer)
            store.applyEvent(pkg, WatchAppEvent.ReceiveStarted)
            val sink = WearLinkBridge.ApkStreamSink(
                store = store,
                packageName = pkg,
                offer = offer,
                onFailure = { _, _, msg -> failureReported = msg },
                onPublishState = {},
            )
            // Turn partial path into a directory so FileOutputStream throws IOException.
            assertTrue(sink.partial.mkdirs())
            assertFailsWith<IOException> {
                sink.write(payload, 0L)
            }
            sink.close(verified = true)

            assertTrue(failureReported != null)
            assertFalse(store.apkFile(pkg).exists())
            assertEquals(WatchAppPhase.REJECTED, store.phaseOf(pkg))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `install request posts notification when backgrounded and launches activity when foregrounded`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = Files.createTempDirectory("wear-request-bal").toFile()
        try {
            val store = WearStore(dir, { 0L }, {})
            val pkg = "com.example.notes"
            store.setCatalog(WearCatalog(listOf(WearCatalogApp(pkg, "Notes", "1.0", 3L))))

            // Grant POST_NOTIFICATIONS in Robolectric shadow so notification posts on API 33+.
            Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            val nm = app.getSystemService(NotificationManager::class.java)
            val shadowNm = Shadows.shadowOf(nm)

            var published = 0
            WearLinkBridge.handleInstallRequest(
                context = app,
                store = store,
                packageName = pkg,
                isForeground = { false },
                onPublishState = { published++ },
            )
            assertEquals(1, published)
            assertTrue(pkg in store.requested.value)
            assertEquals(1, shadowNm.allNotifications.size)
            assertNull(Shadows.shadowOf(app).nextStartedActivity)

            // When foregrounded, launches WearMainActivity directly.
            WearLinkBridge.handleInstallRequest(
                context = app,
                store = store,
                packageName = pkg,
                isForeground = { true },
                onPublishState = { published++ },
            )
            assertEquals(2, published)
            val started = Shadows.shadowOf(app).nextStartedActivity
            assertEquals("com.vayunmathur.appstore.ui.WearMainActivity", started?.component?.className)
        } finally {
            dir.deleteRecursively()
        }
    }
}
