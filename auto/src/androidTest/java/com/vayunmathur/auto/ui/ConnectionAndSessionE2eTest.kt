package com.vayunmathur.auto.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.auto.platform.AudioEvent
import com.vayunmathur.auto.platform.AudioSinkState
import com.vayunmathur.auto.platform.AudioSinkStatus
import com.vayunmathur.auto.platform.AutoSessionState
import com.vayunmathur.auto.platform.InputEvent
import com.vayunmathur.auto.platform.MediaEvent
import com.vayunmathur.auto.platform.MessagingEvent
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.platform.VideoEvent
import com.vayunmathur.auto.platform.VideoInfo
import com.vayunmathur.auto.protocol.AudioGain
import com.vayunmathur.auto.protocol.AudioSinkRole
import com.vayunmathur.auto.protocol.FocusArbitration
import com.vayunmathur.auto.protocol.gal.AudioFocusState
import com.vayunmathur.auto.protocol.gal.VideoFocusMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for `AutoScreen` head-unit connection states and `SessionCard`
 * telemetry rows driven deterministically through [AutoSessionState].
 */
@RunWith(AndroidJUnit4::class)
class ConnectionAndSessionE2eTest {
    @Before
    fun setUp() {
        AutoE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        AutoE2eHarness.resetAppState()
    }

    @Test
    fun connectionStates_disconnectedConnectingProjectingRejected_updateLive() {
        val device = AutoE2eHarness.launchHome()

        // Empty / disconnected baseline.
        AutoE2eHarness.assertRowContains(device, "Connection", "Not connected to a car", maxSwipes = 2)
        AutoE2eHarness.assertRowContains(device, "Session", "No video yet", maxSwipes = 3)
        AutoE2eHarness.assertRowContains(device, "Focus", "Unknown", maxSwipes = 3)
        AutoE2eHarness.assertRowContains(device, "Audio focus", "None", maxSwipes = 3)
        AutoE2eHarness.assertRowContains(device, "Input", "Held", maxSwipes = 3)

        // Socket accepted -> Connecting…
        AutoSessionState.onSocketAccepted()
        AutoE2eHarness.scrollToTop(device, swipes = 3)
        AutoE2eHarness.assertRowContains(device, "Connection", "Connecting…", maxSwipes = 2)

        // Discovery active -> Projecting to <carName>
        AutoSessionState.onActive("Pioneer Head Unit")
        AutoE2eHarness.assertRowContains(device, "Connection", "Projecting to Pioneer Head Unit", maxSwipes = 2)

        // Head unit refusal -> Car rejected this phone
        AutoSessionState.onRejected()
        AutoE2eHarness.assertRowContains(device, "Connection", "Car rejected this phone", maxSwipes = 2)

        // Clean disconnect -> back to Not connected to a car
        AutoSessionState.onDisconnected()
        AutoE2eHarness.assertRowContains(device, "Connection", "Not connected to a car", maxSwipes = 2)
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun sessionCard_liveProjectionTelemetry_rendersEveryChannelRow() {
        val device = AutoE2eHarness.launchHome()

        // Drive a complete deterministic projecting session snapshot.
        AutoSessionState.onSocketAccepted()
        AutoSessionState.onActive("Honda Civic")
        AutoSessionState.onVideoEvent(
            VideoEvent.Setup(
                VideoInfo(width = 800, height = 480, frameRate = 30, configIndex = 0),
            ),
        )
        AutoSessionState.onVideoEvent(VideoEvent.FocusChanged("VIDEO_FOCUS_PROJECTED"))
        val arbitration =
            FocusArbitration().apply {
                onVideoFocus(VideoFocusMode.VIDEO_FOCUS_PROJECTED)
                onAudioFocus(AudioFocusState.AUDIO_FOCUS_STATE_GAIN)
            }
        AutoSessionState.onFocusChanged(arbitration)
        AutoSessionState.onVideoEvent(VideoEvent.FrameSent(presentationTimeUs = 1000L, latencyUs = 4200L))
        AutoSessionState.onVideoEvent(VideoEvent.FrameSent(presentationTimeUs = 2000L, latencyUs = 4200L))
        AutoSessionState.onVideoEvent(VideoEvent.AckReceived(ackSeq = 42L, extraCount = 0))
        AutoSessionState.onVideoEvent(VideoEvent.AckMismatch(expected = 1, actual = 2))
        AutoSessionState.onVideoEvent(VideoEvent.EncoderDrained(framesOut = 2))
        AutoSessionState.onVideoEvent(VideoEvent.SurfaceChanged(valid = true))
        AutoSessionState.onMediaEvent(
            MediaEvent.NowPlayingChanged(
                NowPlayingInfo(
                    title = "Midnight City",
                    artist = "M83",
                    playing = true,
                    positionMs = 15_000L,
                    durationMs = 243_000L,
                ),
            ),
        )
        AutoSessionState.onMessagingEvent(MessagingEvent.ThreadsPosted(count = 3))
        AutoSessionState.onMessagingEvent(MessagingEvent.MessagePosted(threadId = "t-1"))
        AutoSessionState.onMessagingEvent(MessagingEvent.MessagePosted(threadId = "t-2"))
        AutoSessionState.onMessagingEvent(MessagingEvent.ReplyReceived(threadId = "t-1"))
        AutoSessionState.onAudioEvent(
            AudioEvent.SinkStatus(AudioSinkStatus(AudioSinkRole.SYSTEM, AudioSinkState.STARTED, AudioGain.FULL)),
        )
        AutoSessionState.onAudioEvent(
            AudioEvent.SinkStatus(AudioSinkStatus(AudioSinkRole.MEDIA, AudioSinkState.STARTED, AudioGain.DUCKED)),
        )
        AutoSessionState.onAudioEvent(AudioEvent.FramesSent(role = "media", bytes = 4096L))
        AutoSessionState.onAudioEvent(AudioEvent.MusicCaptured(bytes = 2048L))
        AutoSessionState.onAudioEvent(AudioEvent.MicTurn(bytes = 512L))
        AutoSessionState.onAudioEvent(AudioEvent.MicAcked)
        AutoSessionState.onAudioEvent(AudioEvent.MicAcked)
        AutoSessionState.onAudioEvent(AudioEvent.TtsSpoken(chars = 24))
        AutoSessionState.onInputEvent(InputEvent.Touch(action = 0, pointerCount = 1))
        AutoSessionState.onInputEvent(InputEvent.Touch(action = 1, pointerCount = 1))
        AutoSessionState.onInputEvent(InputEvent.Key(keycode = 4, down = true))
        AutoSessionState.onInputEvent(InputEvent.Scroll(delta = 1))
        AutoSessionState.onInputEvent(InputEvent.DroppedNoFocus)
        AutoSessionState.onCredentialExpiry(daysLeft = 5L)

        AutoE2eHarness.scrollToTop(device, swipes = 3)
        AutoE2eHarness.assertRowContains(device, "Connection", "Projecting to Honda Civic", maxSwipes = 2)
        AutoE2eHarness.assertRowContains(device, "Session", "Video 800×480 @ 30 fps, config 0", maxSwipes = 4)
        AutoE2eHarness.assertRowContains(device, "Focus", "Projected", maxSwipes = 4)
        AutoE2eHarness.assertRowContains(device, "Wire focus", "VIDEO_FOCUS_PROJECTED", maxSwipes = 4)
        AutoE2eHarness.assertRowContains(device, "Audio focus", "Gain", maxSwipes = 4)
        AutoE2eHarness.assertRowContains(device, "Input", "Allowed", maxSwipes = 4)
        AutoE2eHarness.assertRowContains(device, "Frames / acks", "2 / 2", maxSwipes = 4)
        AutoE2eHarness.assertRowContains(device, "Ack mismatches", "1", maxSwipes = 6)
        AutoE2eHarness.assertRowContains(device, "Ack sequence", "42", maxSwipes = 6)
        AutoE2eHarness.assertRowContains(device, "Encode latency", "4200 µs", maxSwipes = 6)
        AutoE2eHarness.assertRowContains(device, "Encoder drains", "1", maxSwipes = 6)
        AutoE2eHarness.assertRowContains(device, "Surface", "Valid", maxSwipes = 6)
        AutoE2eHarness.assertRowContains(device, "Now playing", "Midnight City — M83 (Playing)", maxSwipes = 8)
        AutoE2eHarness.assertRowContains(device, "Message threads", "3", maxSwipes = 8)
        AutoE2eHarness.assertRowContains(device, "Messages posted", "2", maxSwipes = 8)
        AutoE2eHarness.assertRowContains(device, "Car replies", "1", maxSwipes = 8)
        AutoE2eHarness.assertRowContains(device, "System audio", "Streaming (Full)", maxSwipes = 10)
        AutoE2eHarness.assertRowContains(device, "Media audio", "Streaming (Ducked)", maxSwipes = 10)
        AutoE2eHarness.assertRowContains(device, "Audio bytes", "4096", maxSwipes = 10)
        AutoE2eHarness.assertRowContains(device, "Music captured", "2048", maxSwipes = 10)
        AutoE2eHarness.assertRowContains(device, "Car mic", "1 turn / 2 acked", maxSwipes = 10)
        AutoE2eHarness.assertRowContains(device, "Car TTS", "1", maxSwipes = 10)
        AutoE2eHarness.assertRowContains(device, "Car touches", "2", maxSwipes = 12)
        AutoE2eHarness.assertRowContains(device, "Car keys", "1", maxSwipes = 12)
        AutoE2eHarness.assertRowContains(device, "Car scrolls", "1", maxSwipes = 12)
        AutoE2eHarness.assertRowContains(device, "Input dropped", "1", maxSwipes = 12)
        AutoE2eHarness.assertRowContains(
            device,
            "Certificate",
            "Expires in 5 days — renew certificate",
            maxSwipes = 12,
        )
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun sessionCard_focusLossAudioFallbacksAndCredentialEscalation_renderAccurately() {
        val device = AutoE2eHarness.launchHome()

        AutoSessionState.onSocketAccepted()
        AutoSessionState.onActive("Mazda 3")

        // Native focus + ducking loss + paused unknown track + unsupported/muted sinks.
        val focus =
            FocusArbitration().apply {
                onVideoFocus(VideoFocusMode.VIDEO_FOCUS_NATIVE)
                onAudioFocus(AudioFocusState.AUDIO_FOCUS_STATE_LOSS_TRANSIENT_CAN_DUCK)
            }
        AutoSessionState.onFocusChanged(focus)
        AutoSessionState.onMediaEvent(
            MediaEvent.NowPlayingChanged(
                NowPlayingInfo(
                    title = null,
                    artist = null,
                    playing = false,
                    positionMs = 0L,
                    durationMs = null,
                ),
            ),
        )
        AutoSessionState.onAudioEvent(
            AudioEvent.SinkStatus(AudioSinkStatus(AudioSinkRole.SYSTEM, AudioSinkState.UNSUPPORTED, AudioGain.MUTED)),
        )
        AutoSessionState.onAudioEvent(
            AudioEvent.SinkStatus(AudioSinkStatus(AudioSinkRole.MEDIA, AudioSinkState.STARTED, AudioGain.MUTED)),
        )
        AutoSessionState.onCredentialExpiry(daysLeft = 120L)

        AutoE2eHarness.scrollToTop(device, swipes = 3)
        AutoE2eHarness.assertRowContains(device, "Focus", "Native", maxSwipes = 4)
        AutoE2eHarness.assertRowContains(device, "Audio focus", "Loss (duck)", maxSwipes = 4)
        AutoE2eHarness.assertRowContains(device, "Input", "Held", maxSwipes = 4)

        // Verify additional AudioFocusState variants live without relaunching.
        focus.onAudioFocus(AudioFocusState.AUDIO_FOCUS_STATE_GAIN_MEDIA_ONLY)
        AutoSessionState.onFocusChanged(focus)
        AutoE2eHarness.assertRowContains(device, "Audio focus", "Gain (media)", maxSwipes = 4)

        focus.onAudioFocus(AudioFocusState.AUDIO_FOCUS_STATE_GAIN_TRANSIENT_GUIDANCE_ONLY)
        AutoSessionState.onFocusChanged(focus)
        AutoE2eHarness.assertRowContains(device, "Audio focus", "Gain (guidance)", maxSwipes = 4)

        focus.onAudioFocus(AudioFocusState.AUDIO_FOCUS_STATE_LOSS)
        AutoSessionState.onFocusChanged(focus)
        AutoE2eHarness.assertRowContains(device, "Audio focus", "Loss", maxSwipes = 4)

        AutoE2eHarness.assertRowContains(
            device,
            "Now playing",
            "Unknown track — Unknown artist (Paused)",
            maxSwipes = 10,
        )
        AutoE2eHarness.assertRowContains(device, "System audio", "Unsupported", maxSwipes = 10)
        AutoE2eHarness.assertRowContains(device, "Media audio", "Streaming (Muted)", maxSwipes = 10)
        AutoE2eHarness.assertRowContains(device, "Certificate", "120 days left", maxSwipes = 12)

        // Escalate through warning, urgent, and expired credential thresholds.
        AutoSessionState.onCredentialExpiry(daysLeft = 45L)
        AutoE2eHarness.assertRowContains(device, "Certificate", "Renew soon — 45 days left", maxSwipes = 4)

        AutoSessionState.onCredentialExpiry(daysLeft = 12L)
        AutoE2eHarness.assertRowContains(device, "Certificate", "Expiring — 12 days left", maxSwipes = 4)

        AutoSessionState.onCredentialExpiry(daysLeft = -1L)
        AutoE2eHarness.assertRowContains(device, "Certificate", "Expired — renew certificate", maxSwipes = 4)
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }
}
