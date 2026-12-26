package com.vayunmathur.cast.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.cast.R
import com.vayunmathur.cast.domain.CastDevice
import com.vayunmathur.cast.platform.CastController
import com.vayunmathur.cast.platform.MirrorActivity
import com.vayunmathur.cast.platform.PairingStore
import com.vayunmathur.cast.platform.ReceiverController
import com.vayunmathur.cast.platform.ReceiverPhase
import com.vayunmathur.cast.platform.connect
import com.vayunmathur.cast.protocol.LyricLine
import com.vayunmathur.cast.protocol.NowPlaying
import com.vayunmathur.cast.protocol.PlaybackState
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage for `:cast` receiver device-name / PIN pairing and `MirrorActivity` states
 * runnable offline on headless `Medium_Phone`:
 * - Real loopback `ReceiverController` + `PairingStore` device-name persistence, live 6-digit PIN
 *   pairing from `MainActivity`, wrong-PIN countdown in lockstep on sender and receiver,
 *   Disconnect, and silent re-pair via stored keys
 * - `MirrorActivity` audio-only `NowPlayingScreen` (no-artwork placeholder, Paused / Buffering
 *   badges, playback speed, timed lyrics) and `TransportOverlay` controls
 */
@RunWith(AndroidJUnit4::class)
class CastReceiverLoopbackE2eTest {
    @Before
    fun setUp() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking {
            DataStoreUtils.getInstance(ctx).setString(TV_FRIENDLY_NAME_KEY, "")
        }
        CastE2eHarness.resetCastState(ctx)
    }

    @Test
    fun receiverController_deviceNamePersistence_pinPairing_disconnect_andSilentRepair() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val customTvName = "Cinema TV"

        val store = PairingStore(ctx)
        val receiverId =
            runBlocking {
                DataStoreUtils.getInstance(ctx).setString(TV_FRIENDLY_NAME_KEY, customTvName)
                assertEquals(customTvName, store.friendlyName(fallback = "Fallback TV"))
                val firstId = store.deviceId()
                assertEquals(firstId, store.deviceId())
                firstId
            }

        // Start the real in-process ReceiverController so both ends run real :cast code over 127.0.0.1.
        ReceiverController.start(ctx)
        assertTrue(
            "ReceiverController did not reach Advertising with configured device name",
            CastE2eHarness.pollUntil {
                val st = ReceiverController.state.value
                st.phase == ReceiverPhase.Advertising &&
                    st.deviceName == customTvName &&
                    (ReceiverController.serverSocket?.localPort ?: 0) > 0
            },
        )
        val receiverPort = ReceiverController.serverSocket!!.localPort
        val realReceiverDevice =
            CastDevice(
                id = receiverId,
                friendlyName = customTvName,
                host = "127.0.0.1",
                port = receiverPort,
            )

        val device = CastE2eHarness.launchMain(instrumentation)
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        CastE2eHarness.waitAny(
            device,
            ctx.getString(R.string.cast_searching),
            ctx.getString(R.string.cast_no_devices),
            ctx.getString(R.string.cast_local_network_blocked),
        )

        val discovery = CastController.discovery(ctx)
        discovery.localNetworkBlockedMutable.value = false
        discovery.devicesMutable.value = listOf(realReceiverDevice)
        CastE2eHarness.waitText(device, customTvName).click()

        // Both ends enter pairing in lockstep: receiver holds the live 6-digit PIN, sender shows the card.
        assertTrue(
            "ReceiverController did not enter Pairing phase",
            CastE2eHarness.pollUntil { ReceiverController.state.value.phase is ReceiverPhase.Pairing },
        )
        val livePin = (ReceiverController.state.value.phase as ReceiverPhase.Pairing).code
        assertEquals(6, livePin.length)
        val pairLabel = ctx.getString(R.string.cast_pair_submit)
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_title, customTvName))

        // Submit a guaranteed-wrong 6-digit PIN first; verify both ends decrement attempts to 2.
        val wrongPin = if (livePin == "000000") "111111" else "000000"
        submitCode(device, wrongPin, pairLabel)
        CastE2eHarness.waitText(device, ctx.resources.getQuantityString(R.plurals.cast_pair_attempts, 2, 2))
        assertTrue(
            "ReceiverController should report 2 attempts left after wrong PIN",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                (ReceiverController.state.value.phase as? ReceiverPhase.Pairing)?.attemptsLeft == 2
            },
        )

        // Submit the real PIN (with pendingMirror = false to avoid system MediaProjection dialog).
        CastController.pendingMirror = false
        submitCode(device, livePin, pairLabel)
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_connected_to, customTvName))
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_status_ready))
        assertTrue(
            "ReceiverController should reach Connected after valid PIN",
            CastE2eHarness.pollUntil { ReceiverController.state.value.phase is ReceiverPhase.Connected },
        )

        // Disconnect returns both phone UI and receiver back to idle/advertising.
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_disconnect)).click()
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        assertTrue(
            "ReceiverController should return to Advertising after phone Disconnect",
            CastE2eHarness.pollUntil { ReceiverController.state.value.phase == ReceiverPhase.Advertising },
        )

        // Second connect authenticates silently using persisted CastPrefs + PairingStore keys (no PIN prompt).
        CastController.connect(ctx, realReceiverDevice, thenMirror = false)
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_connected_to, customTvName))
        assertNull(device.findObject(By.text(ctx.getString(R.string.cast_pair_code_label))))
        assertTrue(
            "ReceiverController should re-authenticate silently to Connected",
            CastE2eHarness.pollUntil { ReceiverController.state.value.phase is ReceiverPhase.Connected },
        )

        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_disconnect)).click()
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun mirrorActivity_audioNowPlaying_pausedBufferingSpeedTimedLyricsAndTransportControls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        CastE2eHarness.grantAllPermissions(instrumentation)
        val device = UiDevice.getInstance(instrumentation)

        ReceiverController.mutableState.update {
            it.copy(
                phase =
                    ReceiverPhase.Mirroring(
                        senderName = "Pixel 9",
                        width = 0,
                        height = 0,
                        appLabel = "Music",
                        hasVideo = false,
                    ),
                nowPlaying =
                    NowPlaying(
                        resourceId = "",
                        title = "Midnight Train",
                        author = "The Testers",
                        album = "Signal Album",
                        lyrics =
                            listOf(
                                LyricLine(atMs = 0L, text = "Intro line"),
                                LyricLine(atMs = 10_000L, text = "First line at ten"),
                                LyricLine(atMs = 30_000L, text = "Chorus line"),
                            ),
                    ),
                playingResourceId = "",
            )
        }
        ReceiverController.onPlaybackState(
            PlaybackState(
                positionMs = 15_000L,
                durationMs = 180_000L,
                playing = false,
                buffering = false,
                speed = 1.5f,
                volume = 0.6f,
                hasNext = true,
                hasPrevious = true,
            ),
        )

        ctx.startActivity(
            Intent(ctx, MirrorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )

        CastE2eHarness.waitText(device, "MUSIC")
        CastE2eHarness.waitText(device, "Midnight Train")
        CastE2eHarness.waitText(device, "The Testers")
        CastE2eHarness.waitText(device, "Signal Album")
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_now_playing_no_artwork))
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_now_playing_paused))
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_transport_speed, "1.5"))
        CastE2eHarness.waitText(device, "First line at ten")
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_transport_hint))

        val prevBtn = CastE2eHarness.waitDesc(device, ctx.getString(R.string.tv_transport_previous))
        val playBtn = CastE2eHarness.waitDesc(device, ctx.getString(R.string.tv_transport_play))
        val nextBtn = CastE2eHarness.waitDesc(device, ctx.getString(R.string.tv_transport_next))
        assertTrue(prevBtn.isEnabled)
        assertTrue(playBtn.isEnabled)
        assertTrue(nextBtn.isEnabled)
        playBtn.click()

        // Transition snapshot to buffering and verify Buffering badge + Pause button label.
        ReceiverController.onPlaybackState(
            PlaybackState(
                positionMs = 16_000L,
                durationMs = 180_000L,
                playing = true,
                buffering = true,
                speed = 1.0f,
                volume = 0.6f,
                hasNext = false,
                hasPrevious = false,
            ),
        )
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_now_playing_buffering))
        CastE2eHarness.waitDesc(device, ctx.getString(R.string.tv_transport_pause))

        // Audio-only controls are pinned, so one Back exits MirrorActivity cleanly.
        device.pressBack()
        CastE2eHarness.waitGone(device, "Midnight Train", CastE2eHarness.SHORT_TIMEOUT_MS)
    }

    private fun submitCode(
        device: UiDevice,
        code: String,
        pairLabel: String,
    ) {
        CastE2eHarness.setPairCode(device, code)
        assertTrue(
            "Pair button did not become enabled for 6-digit code",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(pairLabel))?.isEnabled == true
            },
        )
        CastE2eHarness.waitText(device, pairLabel).click()
    }

    private companion object {
        const val TV_FRIENDLY_NAME_KEY = "tv_friendly_name"
    }
}
