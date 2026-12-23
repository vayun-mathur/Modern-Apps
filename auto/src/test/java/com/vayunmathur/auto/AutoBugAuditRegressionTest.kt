package com.vayunmathur.auto

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.data.PinnedAppsPrefs
import com.vayunmathur.auto.network.HeadUnitServer
import com.vayunmathur.auto.notifications.MessageMirrorService
import com.vayunmathur.auto.platform.CarDisplay
import com.vayunmathur.auto.platform.CarDisplayInput
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.CarStartupService
import com.vayunmathur.auto.platform.CarTts
import com.vayunmathur.auto.platform.DeepLinkResolverActivity
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.MessagingPrefs
import com.vayunmathur.auto.platform.MicSourceChannel
import com.vayunmathur.auto.platform.PhoneStatusMonitor
import com.vayunmathur.auto.platform.TransportState
import com.vayunmathur.auto.platform.UsbTPlusReceiver
import com.vayunmathur.auto.platform.VideoSinkChannel
import com.vayunmathur.auto.platform.WirelessStartupActivity
import com.vayunmathur.auto.platform.WirelessStartupReceiver
import com.vayunmathur.auto.protocol.GalConnection
import com.vayunmathur.auto.protocol.GalMessage
import com.vayunmathur.auto.protocol.GalService
import com.vayunmathur.auto.protocol.GalTransport
import com.vayunmathur.auto.protocol.UsbSessionState
import com.vayunmathur.auto.protocol.gal.MediaSinkService
import com.vayunmathur.auto.protocol.gal.VideoConfiguration
import com.vayunmathur.auto.protocol.gal.VideoResolution
import com.vayunmathur.auto.ui.LauncherBottomBar
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import com.vayunmathur.auto.protocol.gal.Service as GalServiceProto

/**
 * Regression tests for confirmed bugs across :auto (network, platform,
 * telephony/notifications, pinned apps, and car UI).
 */
@RunWith(RobolectricTestRunner::class)
class AutoBugAuditRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val ctx: Context get() = app

    private fun idleMain() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `HeadUnitServer accept aborts immediately when shouldAbort is true`() {
        val port = ServerSocket(0).use { it.localPort }
        val server = HeadUnitServer(port)
        try {
            assertFailsWith<IOException> {
                server.accept(shouldAbort = { true })
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `UsbTPlusReceiver translates detach into detach instead of forceStart`() {
        val accessory =
            UsbAccessory::class.java
                .getDeclaredConstructor()
                .apply {
                    isAccessible = true
                }.newInstance()
        val attach =
            Intent(UsbTPlusReceiver.ACTION_USB_TPLUS_ATTACHED)
                .putExtra(UsbManager.EXTRA_ACCESSORY, accessory)
        UsbTPlusReceiver().onReceive(ctx, attach)
        assertTrue(TransportState.usbState.value != UsbSessionState.DETACHED)

        UsbTPlusReceiver().onReceive(ctx, Intent(UsbTPlusReceiver.ACTION_USB_TPLUS_DETACHED))
        assertEquals(UsbSessionState.DETACHED, TransportState.usbState.value)
    }

    @Test
    fun `DeepLinkResolverActivity translates WIRELESS_STARTUP to BT_START for CarStartupService`() {
        val intent =
            Intent(ctx, DeepLinkResolverActivity::class.java)
                .setAction(WirelessStartupReceiver.ACTION_WIRELESS_STARTUP)
        val controller = Robolectric.buildActivity(DeepLinkResolverActivity::class.java, intent)
        controller.create()
        val started = Shadows.shadowOf(app).nextStartedService
        assertNotNull(started)
        assertEquals(CarStartupService::class.java.name, started.component?.className)
        assertEquals(CarStartupService.ACTION_BT_START, started.action)
        controller.destroy()
    }

    @Test
    fun `WirelessStartupActivity and Receiver start CarStartupService cleanly`() {
        val act = Robolectric.buildActivity(WirelessStartupActivity::class.java).create()
        val fromAct = Shadows.shadowOf(app).nextStartedService
        assertNotNull(fromAct)
        assertEquals(CarStartupService::class.java.name, fromAct.component?.className)
        act.destroy()

        WirelessStartupReceiver().onReceive(ctx, Intent(WirelessStartupReceiver.ACTION_WIRELESS_STARTUP))
        val fromRecv = Shadows.shadowOf(app).nextStartedService
        assertNotNull(fromRecv)
    }

    @Test
    fun `CarDisplayInput drops empty pointers and suppresses orphan UP after card tap`() {
        val dispatched = mutableListOf<Int>()
        val view =
            object : View(ctx) {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    dispatched += event.actionMasked
                    return true
                }
            }
        var cardTaps = 0
        val input =
            CarDisplayInput(
                mainHandler = Handler(Looper.getMainLooper()),
                decorView = { view },
                cardBounds = { CarDisplay.TapBounds(0, 0, 100, 100) },
                onCardTap = { cardTaps++ },
            )

        // Empty pointer list must be dropped without throwing IllegalArgumentException.
        assertFalse(input.injectTouch(MotionEvent.ACTION_POINTER_DOWN, emptyList(), 0))
        idleMain()
        assertTrue(dispatched.isEmpty())

        // Single-pointer DOWN inside card bounds consumes the whole tap gesture (including UP).
        assertTrue(input.injectTouch(MotionEvent.ACTION_DOWN, listOf(Triple(50f, 50f, 0)), 0))
        assertTrue(input.injectTouch(MotionEvent.ACTION_MOVE, listOf(Triple(50f, 50f, 0)), 0))
        assertTrue(input.injectTouch(MotionEvent.ACTION_UP, listOf(Triple(50f, 50f, 0)), 0))
        idleMain()
        assertEquals(1, cardTaps)
        assertTrue(dispatched.isEmpty(), "trailing MOVE/UP after a consumed card tap must not dispatch")
    }

    @Test
    fun `VideoSinkChannel ignores malformed protobuf payloads instead of throwing`() {
        val ssl = SSLContext.getInstance("TLS").apply { init(null, null, null) }
        val transport =
            object : GalTransport {
                override fun read(
                    buffer: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int = -1

                override fun write(
                    bytes: ByteArray,
                    offset: Int,
                    length: Int,
                ) = Unit

                override fun flush() = Unit

                override fun close() = Unit
            }
        val conn = GalConnection(transport, ssl, deviceModel = "Test").also { it.close() }
        val svc =
            GalServiceProto
                .newBuilder()
                .setId(GalService.VIDEO_SINK.id)
                .setMediaSink(
                    MediaSinkService
                        .newBuilder()
                        .addVideoConfigs(
                            VideoConfiguration
                                .newBuilder()
                                .setCodecResolution(VideoResolution.VIDEO_800x480)
                                .setFrameRate(30)
                                .setDensity(160)
                                .build(),
                        ).build(),
                ).build()
        val channel = VideoSinkChannel(ctx, svc, conn)
        val garbage = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x01)
        channel.onMessage(channel.channelId, GalMessage.Media.CONFIG, garbage)
        channel.onMessage(channel.channelId, GalMessage.Video.FOCUS_INDICATION, garbage)
        channel.onMessage(channel.channelId, GalMessage.Media.ACK, garbage)
        channel.release()
        idleMain()
    }

    @Test
    fun `PhoneStatusMonitor start from a Looper-free background thread does not fail`() {
        val monitor = PhoneStatusMonitor(ctx)
        val err = AtomicReference<Throwable?>(null)
        val done = CountDownLatch(1)
        val worker =
            Thread {
                try {
                    monitor.start()
                } catch (t: Throwable) {
                    err.set(t)
                } finally {
                    done.countDown()
                }
            }.apply { start() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        worker.join(1_000)
        assertEquals(null, err.get())
        idleMain()
        monitor.stop()
        idleMain()
    }

    @Test
    fun `MessageMirrorService deduplicates reposts and ignores non-message removals`() {
        MessagingPrefs.setMirroringConsented(ctx, true)
        val svc = Robolectric.buildService(MessageMirrorService::class.java).get()
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("messages", "messages", NotificationManager.IMPORTANCE_LOW),
        )
        val sender = Person.Builder().setName("Ada").build()
        val style =
            NotificationCompat
                .MessagingStyle(sender)
                .addMessage("Hello", 1_700_000_000_000L, sender)
        val msgNotif =
            NotificationCompat
                .Builder(ctx, "messages")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setStyle(style)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .build()
        val otherNotif =
            NotificationCompat
                .Builder(ctx, "messages")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setContentTitle("Weather")
                .setCategory(Notification.CATEGORY_STATUS)
                .build()
        nm.notify("msg", 101, msgNotif)
        nm.notify("other", 102, otherNotif)
        val msgSbn = nm.activeNotifications.first { it.id == 101 }
        val otherSbn = nm.activeNotifications.first { it.id == 102 }

        svc.onListenerDisconnected()
        assertEquals(0, MessageMirrorService.activeMessageCount())

        svc.onNotificationPosted(msgSbn)
        // Reposting the same notification updates it without double-counting.
        svc.onNotificationPosted(msgSbn)
        assertEquals(1, MessageMirrorService.activeMessageCount())

        // Removing an unrelated notification must not decrement the message count.
        svc.onNotificationRemoved(otherSbn)
        assertEquals(1, MessageMirrorService.activeMessageCount())

        svc.onNotificationRemoved(msgSbn)
        assertEquals(0, MessageMirrorService.activeMessageCount())
        MessagingPrefs.setMirroringConsented(ctx, false)
    }

    @Test
    fun `PinnedAppsPrefs toggle and moveBy are atomic and publish to CarLauncherState`() =
        runBlocking {
            PinnedAppsPrefs.setPinned(ctx, emptyList())
            assertTrue(PinnedAppsPrefs.toggle(ctx, "a/1"))
            assertTrue(PinnedAppsPrefs.toggle(ctx, "b/2"))
            assertEquals(listOf("a/1", "b/2"), CarLauncherState.pinnedOrder.value)

            PinnedAppsPrefs.moveBy(ctx, "b/2", -1)
            assertEquals(listOf("b/2", "a/1"), CarLauncherState.pinnedOrder.value)

            assertTrue(PinnedAppsPrefs.toggle(ctx, "b/2"))
            assertEquals(listOf("a/1"), CarLauncherState.pinnedOrder.value)
            PinnedAppsPrefs.setPinned(ctx, emptyList())
        }

    @Test
    fun `CarTts stop deletes pending wav temp files`() {
        val tts = CarTts(ctx, systemSink = { null })
        val tempFile =
            File(ctx.cacheDir, "maauto-tts-test-leak.wav").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
        assertTrue(tempFile.exists())
        val pendingField = CarTts::class.java.getDeclaredField("pending").apply { isAccessible = true }
        val pendingClass = Class.forName("com.vayunmathur.auto.platform.CarTts\$PendingUtterance")
        val ctor = pendingClass.declaredConstructors.first().apply { isAccessible = true }
        val ssl = SSLContext.getInstance("TLS").apply { init(null, null, null) }
        val transport =
            object : GalTransport {
                override fun read(
                    buffer: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int = -1

                override fun write(
                    bytes: ByteArray,
                    offset: Int,
                    length: Int,
                ) = Unit

                override fun flush() = Unit

                override fun close() = Unit
            }
        val conn = GalConnection(transport, ssl, deviceModel = "Test").also { it.close() }
        val sink =
            com.vayunmathur.auto.platform.AudioSinkChannel(
                role = com.vayunmathur.auto.protocol.AudioSinkRole.SYSTEM,
                service = GalServiceProto.newBuilder().setId(4).build(),
                connection = conn,
            )

        @Suppress("UNCHECKED_CAST")
        val map = pendingField.get(tts) as MutableMap<String, Any>
        map[tempFile.name] = ctor.newInstance(sink, tempFile)

        tts.stop()
        assertFalse(tempFile.exists(), "stop() must clean up pending temporary wav files")
        assertTrue(map.isEmpty())
        sink.release()
    }

    @Test
    fun `MicSourceChannel retains chunks with bounded memory`() {
        val ssl = SSLContext.getInstance("TLS").apply { init(null, null, null) }
        val transport =
            object : GalTransport {
                override fun read(
                    buffer: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int = -1

                override fun write(
                    bytes: ByteArray,
                    offset: Int,
                    length: Int,
                ) = Unit

                override fun flush() = Unit

                override fun close() = Unit
            }
        val conn = GalConnection(transport, ssl, deviceModel = "Test").also { it.close() }
        val mic = MicSourceChannel(conn, retentionAllowed = { true })
        mic.onChannelOpen()
        val result = AtomicReference<ByteArray?>(null)
        val latch = CountDownLatch(1)
        mic.beginTurn { pcm ->
            result.set(pcm)
            latch.countDown()
        }
        val chunk = ByteArray(1024) { 7 }
        mic.onMessage(mic.channelId, GalMessage.Media.DATA, chunk)
        mic.onMessage(mic.channelId, GalMessage.Media.DATA, chunk)
        mic.endTurn()
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertEquals(2048, result.get()?.size)
        mic.release()
    }

    @Test
    fun `LauncherBottomBar keeps transient 6th selected app visible alongside 5 pinned apps`() {
        val icon = ColorDrawable(Color.BLUE)
        val apps =
            (1..6).map { i ->
                DiscoveredApp(
                    component = ComponentName("com.example.app$i", "com.example.app$i.Svc"),
                    label = "App$i",
                    icon = icon,
                    categories = emptySet(),
                )
            }
        rule.setContent {
            LauncherBottomBar(
                pinned = apps,
                selectedId = apps[5].id,
                onHome = {},
                onPin = {},
            )
        }
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasContentDescription("App6")).fetchSemanticsNodes().size == 1
        }
        rule.onNode(hasContentDescription("App6")).assertExists()
    }
}
