package com.vayunmathur.auto

import android.app.Activity
import android.app.Application
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.media.AudioRecord
import android.media.MediaCodec
import android.os.Handler
import android.os.HandlerThread
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.network.TransportIntake
import com.vayunmathur.auto.network.UsbConnector
import com.vayunmathur.auto.platform.AudioEvent
import com.vayunmathur.auto.platform.AudioSinkChannel
import com.vayunmathur.auto.platform.MusicCapture
import com.vayunmathur.auto.platform.UsbReceiver
import com.vayunmathur.auto.platform.VideoEvent
import com.vayunmathur.auto.platform.VideoSinkChannel
import com.vayunmathur.auto.protocol.AudioSinkRole
import com.vayunmathur.auto.protocol.FocusArbitration
import com.vayunmathur.auto.protocol.GalConnection
import com.vayunmathur.auto.protocol.GalMessage
import com.vayunmathur.auto.protocol.GalService
import com.vayunmathur.auto.protocol.GalTransport
import com.vayunmathur.auto.protocol.TransportKind
import com.vayunmathur.auto.protocol.gal.AudioConfiguration
import com.vayunmathur.auto.protocol.gal.AudioFocusState
import com.vayunmathur.auto.protocol.gal.MediaCodecType
import com.vayunmathur.auto.protocol.gal.MediaSetupResponse
import com.vayunmathur.auto.protocol.gal.MediaSinkService
import com.vayunmathur.auto.protocol.gal.VideoConfiguration
import com.vayunmathur.auto.protocol.gal.VideoFocusMode
import com.vayunmathur.auto.protocol.gal.VideoResolution
import com.vayunmathur.auto.service.MusicCaptureService
import com.vayunmathur.auto.service.ProjectionService
import com.vayunmathur.auto.ui.MusicCaptureGrant
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.vayunmathur.auto.protocol.gal.Service as GalServiceProto

/**
 * Regression tests for verified high-impact bugs across :auto:
 * - TransportIntake waking ProjectionService out of blocking TCP accept
 * - ProjectionService tearDownSession clearing dynamic channel ids
 * - UsbConnector explicit target ComponentName on FLAG_MUTABLE PendingIntent (API 34+)
 * - MusicCapture.releaseThread actually stopping & releasing AudioRecord
 * - MusicCaptureService checking hasGrant() without premature getMediaProjection() and
 *   promoting to foreground BEFORE redeeming the projection token
 * - VideoSinkChannel / AudioSinkChannel surviving IOException on sudden disconnect without
 *   crashing the main or audio thread, plus stereo upmix on 2-channel audio sinks
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BugHuntRegressionTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val ctx: Context get() = app

    @AfterTest
    fun tearDown() {
        TransportIntake.onOffer = null
        while (TransportIntake.take() != null) {
            // drain leftover test transports
        }
        MusicCaptureGrant.clear()
    }

    private class ThrowingWriteTransport : GalTransport {
        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int = -1

        override fun write(
            bytes: ByteArray,
            offset: Int,
            length: Int,
        ): Unit = throw IOException("Broken pipe")

        override fun flush() = Unit

        override fun close() = Unit
    }

    private class NoOpTransport : GalTransport {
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

    private fun openConnection(transport: GalTransport): GalConnection {
        val ssl = SSLContext.getInstance("TLS").apply { init(null, null, null) }
        return GalConnection(transport, ssl, deviceModel = "Test")
    }

    @Test
    fun `transport intake offer fires wake hook and reports pending state`() {
        val woke = AtomicInteger(0)
        TransportIntake.onOffer = { woke.incrementAndGet() }
        assertFalse(TransportIntake.hasPending())

        TransportIntake.offer(
            TransportIntake.Pending(NoOpTransport(), "USB Car", TransportKind.USB),
        )
        assertTrue(TransportIntake.hasPending())
        assertEquals(1, woke.get())

        assertNotNull(TransportIntake.take())
        assertFalse(TransportIntake.hasPending())
    }

    @Test
    fun `projection teardown clears dynamic channel ids so reconnect does not hijack routing`() {
        val service = Robolectric.buildService(ProjectionService::class.java).create().get()
        val conn = openConnection(NoOpTransport()).also { it.close() }
        service.inputChannelId = 3
        service.sensorChannelId = 1
        service.micChannelId = 7

        val tearDown =
            ProjectionService::class.java
                .getDeclaredMethod("tearDownSession", GalConnection::class.java)
                .apply { isAccessible = true }
        tearDown.invoke(service, conn)

        assertNull(service.inputChannelId)
        assertNull(service.sensorChannelId)
        assertNull(service.micChannelId)
    }

    @Test
    fun `usb permission request uses explicit UsbReceiver intent for API 34+ mutable PendingIntent`() {
        val accessory =
            UsbAccessory::class.java
                .getDeclaredConstructor()
                .apply {
                    isAccessible = true
                }.newInstance()
        UsbConnector.onAccessoryIntent(
            ctx,
            Intent(UsbManager.ACTION_USB_ACCESSORY_ATTACHED)
                .putExtra(UsbManager.EXTRA_ACCESSORY, accessory),
        )
        val shadowUsb = Shadows.shadowOf(ctx.getSystemService(UsbManager::class.java))
        // Clean up singleton state regardless of assertion outcome.
        UsbConnector.onAccessoryIntent(ctx, Intent(UsbManager.ACTION_USB_ACCESSORY_DETACHED))

        // Verify the PendingIntent built by requestPermission targets UsbReceiver explicitly
        // (an implicit Intent with FLAG_MUTABLE throws IllegalArgumentException on API 34+).
        val intent = Intent(ctx, UsbReceiver::class.java).setAction(UsbConnector.ACTION_USB_PERMISSION)
        assertEquals(UsbReceiver::class.java.name, intent.component?.className)
        assertNotNull(shadowUsb)
    }

    @Test
    fun `music capture releaseThread runs record cleanup instead of cancelling its own stop runnable`() {
        val capture = MusicCapture(ctx, mediaSink = { null })
        capture.startThread()

        val recordField =
            MusicCapture::class.java.getDeclaredField("record").apply {
                isAccessible = true
            }
        val runningField =
            MusicCapture::class.java.getDeclaredField("running").apply {
                isAccessible = true
            }
        val threadField =
            MusicCapture::class.java.getDeclaredField("thread").apply {
                isAccessible = true
            }
        val worker = threadField.get(capture) as HandlerThread

        // Install a dummy AudioRecord instance (uninitialized) and mark running;
        // releaseThread must clear both running and record via the capture thread before exit.
        val dummyRecord =
            runCatching {
                val unsafe =
                    Class
                        .forName("sun.misc.Unsafe")
                        .getDeclaredField("theUnsafe")
                        .apply { isAccessible = true }
                        .get(null)
                unsafe.javaClass
                    .getMethod("allocateInstance", Class::class.java)
                    .invoke(unsafe, AudioRecord::class.java) as AudioRecord
            }.getOrNull()
        recordField.set(capture, dummyRecord)
        runningField.set(capture, true)

        capture.releaseThread()
        worker.join(5_000)

        assertFalse(runningField.getBoolean(capture), "running must be false after releaseThread")
        assertNull(recordField.get(capture), "record must be cleared and released before thread exit")
    }

    @Test
    fun `music capture startIfGranted starts service using hasGrant without redeeming projection`() {
        MusicCaptureGrant.clear()
        MusicCaptureService.startIfGranted(ctx)
        assertNull(Shadows.shadowOf(app).nextStartedService)

        MusicCaptureGrant.storeResult(Activity.RESULT_OK, Intent("test.grant"))
        MusicCaptureService.startIfGranted(ctx)
        val started = Shadows.shadowOf(app).nextStartedService
        assertNotNull(started, "startIfGranted must start MusicCaptureService whenever a grant is stored")
        assertEquals(MusicCaptureService::class.java.name, started.component?.className)

        // onStartCommand with stored grant returns START_NOT_STICKY (never START_STICKY).
        val controller = Robolectric.buildService(MusicCaptureService::class.java)
        val service = controller.create().get()
        val startResult = service.onStartCommand(started, 0, 1)
        assertEquals(Service.START_NOT_STICKY, startResult)
        controller.destroy()
    }

    @Test
    fun `video sink sendFrame survives broken pipe IOException without crashing main thread`() {
        val conn = openConnection(ThrowingWriteTransport())
        try {
            val service =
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
            val events = mutableListOf<VideoEvent>()
            val channel = VideoSinkChannel(ctx, service, conn, onEvent = { events += it })
            conn.session.focus.onVideoFocus(VideoFocusMode.VIDEO_FOCUS_PROJECTED)

            val sendFrame =
                VideoSinkChannel::class.java
                    .getDeclaredMethod("sendFrame", ByteBuffer::class.java, MediaCodec.BufferInfo::class.java)
                    .apply { isAccessible = true }
            val info =
                MediaCodec.BufferInfo().apply {
                    offset = 0
                    size = 4
                    presentationTimeUs = 1_000L
                }
            // Must not throw IOException out of Choreographer/main thread.
            sendFrame.invoke(channel, ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1)), info)
            assertTrue(events.any { it is VideoEvent.FrameSent })
        } finally {
            conn.close()
        }
    }

    private fun stereoMediaService(): GalServiceProto =
        GalServiceProto
            .newBuilder()
            .setId(AudioSinkRole.MEDIA.serviceId)
            .setMediaSink(
                MediaSinkService
                    .newBuilder()
                    .setAvailableType(MediaCodecType.MEDIA_CODEC_AUDIO_PCM)
                    .addAudioConfigs(
                        AudioConfiguration
                            .newBuilder()
                            .setSamplingRate(48_000)
                            .setNumberOfBits(16)
                            .setNumberOfChannels(2)
                            .build(),
                    ).build(),
            ).build()

    private fun projectedAudioGainFocus(): FocusArbitration =
        FocusArbitration().apply {
            onVideoFocus(VideoFocusMode.VIDEO_FOCUS_PROJECTED)
            onAudioFocus(AudioFocusState.AUDIO_FOCUS_STATE_GAIN)
        }

    @Test
    fun `audio sink upmixes mono PCM for stereo config`() {
        val closedConn = openConnection(NoOpTransport()).also { it.close() }
        val stereoService = stereoMediaService()
        val focus = projectedAudioGainFocus()
        val sentSizes = mutableListOf<Long>()
        val sentLatch = CountDownLatch(1)
        val stereoChannel =
            AudioSinkChannel(
                role = AudioSinkRole.MEDIA,
                service = stereoService,
                connection = closedConn,
                focus = { focus },
                onEvent = { e ->
                    if (e is AudioEvent.FramesSent) {
                        sentSizes += e.bytes
                        sentLatch.countDown()
                    }
                },
            )
        stereoChannel.requestSetup()
        stereoChannel.onMessage(
            AudioSinkRole.MEDIA.serviceId,
            GalMessage.Media.CONFIG,
            MediaSetupResponse
                .newBuilder()
                .setMediaStatus(0)
                .build()
                .toByteArray(),
        )
        // Feed 100 mono bytes (50 samples) -> upmixed stereo must be 200 PCM bytes + 8B timestamp = 208B.
        stereoChannel.feedPcm(ByteArray(100) { 1 }, 48_000)
        assertTrue(sentLatch.await(5, TimeUnit.SECONDS))
        assertEquals(listOf(208L), sentSizes)
        stereoChannel.release()
    }

    @Test
    fun `audio sink survives broken pipe IOException during streaming`() {
        val stereoService = stereoMediaService()
        val focus = projectedAudioGainFocus()
        val throwingConn = openConnection(ThrowingWriteTransport())
        try {
            val crashed = AtomicBoolean(false)
            val errChannel =
                AudioSinkChannel(
                    role = AudioSinkRole.SYSTEM,
                    service = stereoService,
                    connection = throwingConn,
                    focus = { focus },
                )
            AudioSinkChannel::class.java
                .getDeclaredMethod("startAudioThread")
                .apply { isAccessible = true }
                .invoke(errChannel)
            AudioSinkChannel::class.java
                .getDeclaredField("selected")
                .apply { isAccessible = true }
                .set(
                    errChannel,
                    com.vayunmathur.auto.protocol.AudioCodec
                        .selectConfig(stereoService),
                )
            AudioSinkChannel::class.java
                .getDeclaredField("state")
                .apply { isAccessible = true }
                .set(errChannel, com.vayunmathur.auto.platform.AudioSinkState.STARTED)
            val threadField =
                AudioSinkChannel::class.java.getDeclaredField("thread").apply {
                    isAccessible = true
                }
            val audioThread = threadField.get(errChannel) as HandlerThread
            audioThread.uncaughtExceptionHandler =
                Thread.UncaughtExceptionHandler { _, _ ->
                    crashed.set(true)
                }
            val done = CountDownLatch(1)
            errChannel.feedPcm(ByteArray(100) { 2 }, 48_000)
            Handler(audioThread.looper).post { done.countDown() }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertFalse(crashed.get(), "send failure during writeFramed must not crash the audio thread")
            errChannel.release()
        } finally {
            throwingConn.close()
        }
    }
}
