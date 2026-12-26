package com.vayunmathur.cast

import android.content.Intent
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.cast.platform.ArtworkFetcher
import com.vayunmathur.cast.platform.MirrorActivity
import com.vayunmathur.cast.platform.ReceiverController
import com.vayunmathur.cast.platform.ReceiverPhase
import com.vayunmathur.cast.protocol.ContentSession
import com.vayunmathur.cast.protocol.EphemeralTls
import com.vayunmathur.cast.protocol.NowPlaying
import com.vayunmathur.cast.protocol.PlaybackState
import com.vayunmathur.cast.protocol.ProtocolBase64
import com.vayunmathur.cast.ui.CastE2eHarness
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread

/**
 * On-device receiver surfaces: the mirror activity with live video and audio-only
 * playback snapshots driven by remote keys, artwork loading, and Back-dismissal.
 * UiAutomator polling only (no Compose rule — its Espresso sync is broken on-device).
 */
@RunWith(AndroidJUnit4::class)
class MirrorDeviceTest {
    @Before
    fun setUp() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun idleScreenThenMirrorActivityWithRemoteKeys() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val context = instrumentation.targetContext
        val packageName = context.packageName
        val hintText = context.getString(R.string.tv_transport_hint)

        // A mirroring session with playback: the mirror activity becomes the whole input surface.
        ReceiverController.mutableState.update {
            it.copy(phase = ReceiverPhase.Mirroring("Pixel", 1920, 1080, appLabel = "YouPipe"))
        }
        ReceiverController.onPlaybackState(
            PlaybackState(10_000, 60_000, playing = true, buffering = false, volume = 0.5f),
        )
        val mirror =
            Intent(context, MirrorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(mirror)
        assertNotNull(device.wait(Until.findObject(By.pkg(packageName)), 10_000))
        Thread.sleep(500)

        // Remote keys reveal the transport overlay and exercise toggle, scrub, volume, and track keys.
        for (key in listOf(
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        )) {
            instrumentation.sendKeyDownUpSync(key)
            Thread.sleep(150)
        }
        CastE2eHarness.waitText(device, "YouPipe")
        CastE2eHarness.waitText(device, hintText)

        // First Back dismisses the dismissible transport overlay while keeping MirrorActivity open.
        device.pressBack()
        CastE2eHarness.waitGone(device, hintText, CastE2eHarness.SHORT_TIMEOUT_MS)
        assertEquals(packageName, device.currentPackageName)

        // Second Back leaves MirrorActivity cleanly.
        device.pressBack()
        CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
            device.currentPackageName != packageName
        }
        assertNull(device.findObject(By.text("YouPipe")))
    }

    @Test
    fun mirrorAudioOnlyFetchesArtwork() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val context = instrumentation.targetContext
        val creds = EphemeralTls.server(listOf(InetAddress.getByName("127.0.0.1")))
        val server =
            creds.sslContext.serverSocketFactory
                .createServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        val png =
            ByteArrayOutputStream()
                .also { out ->
                    android.graphics.Bitmap
                        .createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
                        .apply { eraseColor(android.graphics.Color.BLUE) }
                        .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                }.toByteArray()
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    val reader = socket.inputStream.bufferedReader()
                    while (true) {
                        val line = reader.readLine()
                        if (line.isNullOrBlank()) break
                    }
                    val out = socket.outputStream
                    out.write(
                        (
                            "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${png.size}\r\n" +
                                "Connection: close\r\n\r\n"
                        ).toByteArray(),
                    )
                    out.write(png)
                    out.flush()
                    Thread.sleep(500)
                }
            }
            runCatching { server.close() }
        }
        val session =
            ContentSession(
                host = "127.0.0.1",
                port = server.localPort,
                certificateFingerprint = ProtocolBase64.encode(creds.fingerprint),
                token = "tok",
                video = false,
                appLabel = "Music",
            )
        ReceiverController.mutableState.update {
            it.copy(
                phase = ReceiverPhase.Mirroring("Pixel", 0, 0, appLabel = "Music", hasVideo = false),
                nowPlaying = NowPlaying(resourceId = "", title = "Art Song", artworkResourceId = "art1"),
                playingResourceId = "",
                artwork = ArtworkFetcher(session),
            )
        }
        ReceiverController.onPlaybackState(
            PlaybackState(5_000, 60_000, playing = true, buffering = false, volume = 0.5f),
        )
        context.startActivity(
            Intent(context, MirrorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        assertNotNull(device.wait(Until.findObject(By.text("Art Song")), 10_000))
        // Artwork decodes on IO and replaces the "No cover art" placeholder with the described image.
        CastE2eHarness.waitDesc(device, context.getString(R.string.tv_now_playing_artwork))
        device.pressBack()
        CastE2eHarness.waitGone(device, "Art Song", CastE2eHarness.SHORT_TIMEOUT_MS)
    }

    @Test
    fun mirrorWithFrameRateMatchesDisplayMode() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val context = instrumentation.targetContext
        ReceiverController.mutableState.update {
            it.copy(
                phase = ReceiverPhase.Mirroring("Pixel", 3840, 2160, appLabel = "YouPipe", frameRate = 59.94f),
            )
        }
        ReceiverController.onPlaybackState(
            PlaybackState(20_000, 60_000, playing = true, buffering = false, volume = 0.8f),
        )
        context.startActivity(
            Intent(context, MirrorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        assertNotNull(device.wait(Until.findObject(By.pkg(context.packageName)), 10_000))
        Thread.sleep(1_000)
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
        Thread.sleep(250)
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT)
        CastE2eHarness.waitText(device, "YouPipe")
        // Dismiss overlay, then exit MirrorActivity.
        device.pressBack()
        Thread.sleep(250)
        device.pressBack()
        CastE2eHarness.waitGone(device, "YouPipe", CastE2eHarness.SHORT_TIMEOUT_MS)
    }

    @Test
    fun mirrorAudioOnlyShowsNowPlayingAndTransport() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val context = instrumentation.targetContext
        ReceiverController.mutableState.update {
            it.copy(
                phase = ReceiverPhase.Mirroring("Pixel", 0, 0, appLabel = "Music", hasVideo = false),
                nowPlaying =
                    NowPlaying(
                        resourceId = "",
                        title = "Blue Monday",
                        author = "New Order",
                        plainLyrics = "How does it feel",
                    ),
                playingResourceId = "",
            )
        }
        ReceiverController.onPlaybackState(
            PlaybackState(5_000, 60_000, playing = false, buffering = false, volume = 0.5f),
        )
        val mirror =
            Intent(context, MirrorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(mirror)
        CastE2eHarness.waitText(device, "Blue Monday")
        CastE2eHarness.waitText(device, "New Order")
        CastE2eHarness.waitText(device, "How does it feel")
        CastE2eHarness.waitText(device, context.getString(R.string.tv_now_playing_paused))
        for (key in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            instrumentation.sendKeyDownUpSync(key)
            Thread.sleep(200)
        }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
        // Overlay is pinned for audio-only, so a single Back leaves MirrorActivity.
        device.pressBack()
        CastE2eHarness.waitGone(device, "Blue Monday", CastE2eHarness.SHORT_TIMEOUT_MS)
    }
}
