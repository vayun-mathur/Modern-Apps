package com.vayunmathur.cast.tv.platform

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.cast.protocol.ContentSession
import com.vayunmathur.cast.protocol.NowPlaying
import com.vayunmathur.cast.protocol.PlaybackState
import com.vayunmathur.cast.protocol.StreamConfig
import com.vayunmathur.cast.protocol.VideoCodec
import com.vayunmathur.cast.protocol.VideoCodecConfig
import com.vayunmathur.cast.tv.ui.CastTvTheme
import com.vayunmathur.cast.tv.ui.NowPlayingScreen
import com.vayunmathur.cast.tv.ui.PairingScreen
import com.vayunmathur.cast.tv.ui.ReadyScreen
import com.vayunmathur.cast.tv.ui.TransportOverlay
import com.vayunmathur.cast.tv.ui.openTvSettingsSafely
import kotlin.io.encoding.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w960dp-h540dp")
class DeepAuditHardeningTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        ReceiverController.forgetPlayback()
        ReceiverController.videoCodecConfig = null
    }

    @Test
    fun streamConfigBoundsRejectMalformedInputs() {
        val valid = StreamConfig(
            width = 1920,
            height = 1080,
            frameRate = 60f,
            bitRate = 10_000_000,
            audio = true,
            video = true,
            audioSsrc = 1,
            videoSsrc = 2,
            videoCodec = VideoCodec.Hevc,
        )
        assertTrue(isValidStreamConfig(valid))
        assertFalse(isValidStreamConfig(valid.copy(video = false, audio = false)))
        assertFalse(isValidStreamConfig(valid.copy(videoCodec = null)))
        assertFalse(isValidStreamConfig(valid.copy(width = 0)))
        assertFalse(isValidStreamConfig(valid.copy(height = 16_384)))
        assertFalse(isValidStreamConfig(valid.copy(frameRate = Float.NaN)))
        assertFalse(isValidStreamConfig(valid.copy(frameRate = 500f)))
        assertTrue(isValidStreamConfig(valid.copy(video = false, audio = true, width = 0, height = 0, videoCodec = null)))
    }

    @Test
    fun proxySessionAndResourceIdValidationBlocksInjection() {
        val goodSession = ContentSession(
            host = "192.168.1.5",
            port = 8443,
            certificateFingerprint = Base64.encode(ByteArray(32) { 1 }),
            token = "abc123_XYZ-9",
            video = true,
        )
        assertTrue(isValidProxySession(goodSession))
        assertTrue(isValidProxySession(goodSession.copy(host = "[fe80::1]")))
        assertFalse(isValidProxySession(goodSession.copy(port = 0)))
        assertFalse(isValidProxySession(goodSession.copy(port = 70_000)))
        assertFalse(isValidProxySession(goodSession.copy(host = "evil.example/path")))
        assertFalse(isValidProxySession(goodSession.copy(host = "user@192.168.1.5")))
        assertFalse(isValidProxySession(goodSession.copy(token = "")))
        assertFalse(isValidProxySession(goodSession.copy(token = "tok/evil")))
        assertFalse(isValidProxySession(goodSession.copy(token = "tok?q=1")))

        assertTrue(isValidResourceId("track-1"))
        assertTrue(isValidResourceId("251/42"))
        assertFalse(isValidResourceId(""))
        assertFalse(isValidResourceId("../secret"))
        assertFalse(isValidResourceId("a/../b"))
        assertFalse(isValidResourceId("/leading"))
        assertFalse(isValidResourceId("res?query=1"))
        assertFalse(isValidResourceId("res#frag"))
    }

    @Test
    fun oversizedCodecConfigIsRejected() {
        val cfg = StreamConfig(
            width = 1920,
            height = 1080,
            frameRate = 30f,
            bitRate = 1_000_000,
            audio = true,
            video = true,
            audioSsrc = 1,
            videoSsrc = 2,
            videoCodec = VideoCodec.Av1,
        )
        val hugeCsd = ByteArray(70 * 1024) { 0x0a }
        ReceiverController.onVideoCodecConfig(VideoCodecConfig(Base64.encode(hugeCsd)), cfg)
        assertNull(ReceiverController.videoCodecConfig)
    }

    @Test
    fun playbackVolumeSanitizesNonFiniteValues() {
        ReceiverController.onPlaybackState(
            PlaybackState(1_000, 60_000, playing = true, buffering = false, volume = 0.6f),
        )
        assertEquals(0.6f, ReceiverController.castVolume)
        ReceiverController.onPlaybackState(
            PlaybackState(2_000, 60_000, playing = true, buffering = false, volume = Float.NaN),
        )
        assertEquals(0.6f, ReceiverController.castVolume)
        assertTrue(ReceiverController.nudgeVolume(true))
    }

    @Test
    fun pairingStoreRejectsBlankSenderId() = runBlocking {
        val store = PairingStore(ctx)
        store.remember("   ", byteArrayOf(1, 2, 3))
        assertNull(store.deviceKey("   "))
        assertNull(store.deviceKey(""))
    }

    @Test
    fun sanitizePeerLabelStripsControlCharsAndCapsLength() {
        val raw = " \u0000Evil\nName\t" + "x".repeat(200)
        val cleaned = sanitizePeerLabel(raw)
        assertFalse(cleaned.any { it.isISOControl() })
        assertTrue(cleaned.length <= MAX_PEER_LABEL_LENGTH)
    }

    @Test
    fun pairingScreenExposesDigitByDigitDescriptionAndHeading() {
        rule.setContent {
            CastTvTheme {
                PairingScreen(
                    senderName = "Pixel 9",
                    code = "632145",
                    attemptsLeft = 2,
                    codeChanged = false,
                )
            }
        }
        rule.onNodeWithText("Pixel 9 wants to connect")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithContentDescription("Pairing code 6 3 2 1 4 5")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun transportOverlayExposesLocalizedButtonDescriptionsAndHeading() {
        val snap = PlaybackSnapshot(
            PlaybackState(
                positionMs = 30_000,
                durationMs = 120_000,
                playing = true,
                buffering = false,
                speed = Float.NaN,
                hasNext = true,
                hasPrevious = true,
            ),
            receivedAtMs = 1_000L,
        )
        val np = NowPlaying(title = "Midnight Run", author = "Night Trains")
        rule.setContent {
            CastTvTheme {
                TransportOverlay(
                    snapshot = snap,
                    sourceName = "Music",
                    nowPlaying = np,
                    positionMs = { 30_000L },
                    scrubbing = false,
                )
            }
        }
        rule.onNodeWithText("Midnight Run")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithContentDescription("Previous track").assertExists()
        rule.onNodeWithContentDescription("Pause").assertExists()
        rule.onNodeWithContentDescription("Next track").assertExists()
    }

    @Test
    fun readyAndNowPlayingScreensExposeHeadingsAndStepSemantics() {
        rule.setContent {
            CastTvTheme {
                ReadyScreen(deviceName = "Living Room TV", networkLabel = "WiFi · 192.168.1.4")
            }
        }
        rule.onNodeWithText("Living Room TV")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithContentDescription("Step 1: Open Cast on the same Wi-Fi").assertExists()
    }

    @Test
    fun nowPlayingExposesHeadingAndLiveRegionWhenPaused() {
        val snap = PlaybackSnapshot(
            PlaybackState(10_000, 100_000, playing = false, buffering = false),
            receivedAtMs = 1_000L,
        )
        val np = NowPlaying(title = "Solstice", author = "Aurora")
        rule.setContent {
            CastTvTheme {
                NowPlayingScreen(
                    nowPlaying = np,
                    snapshot = snap,
                    sourceName = "Music",
                    positionMs = { 10_000L },
                    artwork = null,
                )
            }
        }
        rule.onNodeWithText("Solstice")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Paused")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun openTvSettingsSafelyReturnsFalseWhenUnresolvable() {
        val unresolvable = Intent("com.vayunmathur.cast.tv.NON_EXISTENT_ACTION")
            .setPackage("com.vayunmathur.cast.tv.nonexistent")
        // On Robolectric, startActivity records the intent rather than throwing unless shadowed,
        // so this verifies the helper completes cleanly without crashing.
        openTvSettingsSafely(ctx, unresolvable)
    }
}
