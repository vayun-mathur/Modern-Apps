package com.vayunmathur.cast.ui

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.cast.R
import com.vayunmathur.cast.data.CastPrefs
import com.vayunmathur.cast.domain.CastDevice
import com.vayunmathur.cast.domain.ClientFailure
import com.vayunmathur.cast.domain.ClientPhase
import com.vayunmathur.cast.domain.ClientState
import com.vayunmathur.cast.platform.CastController
import com.vayunmathur.cast.platform.MirrorPhase
import com.vayunmathur.cast.platform.connect
import com.vayunmathur.cast.platform.mirror.MirrorDegradation
import com.vayunmathur.cast.platform.submitPairCode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage for the `:cast` phone sender UI (`MainActivity` / `CastContent`):
 * - Discovery / empty / scanning / Refresh button cycle
 * - Discovered device list sorting, version-mismatch error + Try again, closed-port recovery
 * - Every `ClientFailure` state and conditional `Try again` action
 * - Full inline PIN pairing against a deterministic loopback `:cast:protocol` TV
 *   (non-digit filtering, short-code disabled gate, wrong PIN attempts 2 -> 1 -> rotated code,
 *   valid PIN confirmation, persisted `CastPrefs.deviceKey`, Ready card, and Disconnect)
 * - Mirror status card states (`Ready`, `Negotiating`, `Mirroring`, `Stop mirroring`, `Failed` +
 *   audio/video degraded notices)
 */
@RunWith(AndroidJUnit4::class)
class CastSenderE2eTest {
    @Before
    fun setUp() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun discovery_emptyState_andRefreshRestartsScan() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)

        val heading = ctx.getString(R.string.cast_devices_heading)
        val noDevices = ctx.getString(R.string.cast_no_devices)
        val noDevicesHint = ctx.getString(R.string.cast_no_devices_hint)
        val searching = ctx.getString(R.string.cast_searching)
        val blocked = ctx.getString(R.string.cast_local_network_blocked)

        CastE2eHarness.waitText(device, ctx.getString(R.string.app_name))
        CastE2eHarness.waitText(device, heading)

        val settled = CastE2eHarness.waitAny(device, noDevices, blocked)
        if (settled == blocked) {
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_open_settings))
            return
        }

        CastE2eHarness.waitText(device, noDevicesHint)
        CastE2eHarness.waitDesc(device, CastE2eHarness.REFRESH_DESC)
        assertTrue(
            "Refresh button must become enabled once scanning stops",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                device
                    .findObject(By.desc(CastE2eHarness.REFRESH_DESC))
                    ?.let(CastE2eHarness::isControlEnabled) == true
            },
        )
        CastE2eHarness.waitDesc(device, CastE2eHarness.REFRESH_DESC).click()

        // Tapping Refresh restarts the scan indicator and disables the button while scanning.
        CastE2eHarness.waitText(device, searching)
        assertTrue(
            "Refresh button should be disabled while scanning",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                val refreshWhileScanning = device.findObject(By.desc(CastE2eHarness.REFRESH_DESC))
                refreshWhileScanning == null || !CastE2eHarness.isControlEnabled(refreshWhileScanning)
            },
        )

        // Scan indicator times out after SCAN_INDICATOR_MS and returns cleanly to the empty state.
        CastE2eHarness.waitText(device, noDevices)
        CastE2eHarness.waitText(device, noDevicesHint)
        assertTrue(
            "Refresh button should re-enable after scan settles",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                device
                    .findObject(By.desc(CastE2eHarness.REFRESH_DESC))
                    ?.let(CastE2eHarness::isControlEnabled) == true
            },
        )
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun discoveredDevices_sortedAlphabetically_versionMismatchShowsErrorAndRetry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)
        waitMainReady(device, ctx)

        val livingRoom =
            CastDevice(
                id = "tv-e2e-sort-living",
                friendlyName = "Living Room TV",
                host = "127.0.0.1",
                port = 49_001,
            )
        val bedroomMismatch =
            CastDevice(
                id = "tv-e2e-sort-bedroom",
                friendlyName = "Bedroom TV",
                host = "127.0.0.2",
                port = 49_002,
                protocolVersion = UNSUPPORTED_PROTOCOL_VERSION,
            )
        val discovery = CastController.discovery(ctx)
        discovery.localNetworkBlockedMutable.value = false
        // Provided intentionally unsorted; CastViewModel sorts alphabetically by friendlyName.
        discovery.devicesMutable.value = listOf(livingRoom, bedroomMismatch)

        val bedroomRow = CastE2eHarness.waitText(device, bedroomMismatch.friendlyName)
        val livingRow = CastE2eHarness.waitText(device, livingRoom.friendlyName)
        CastE2eHarness.waitText(device, livingRoom.host)
        CastE2eHarness.waitText(device, bedroomMismatch.host)
        assertTrue(
            "devices should be sorted alphabetically (Bedroom TV above Living Room TV)",
            bedroomRow.visibleBounds.top < livingRow.visibleBounds.top,
        )

        // Selecting a version-mismatched device fails immediately and exposes Try again.
        bedroomRow.click()
        val mismatchError = ctx.getString(R.string.cast_version_mismatch)
        val retryLabel = ctx.getString(R.string.cast_retry)
        CastE2eHarness.waitText(device, mismatchError)
        val retryBtn = CastE2eHarness.waitText(device, retryLabel)
        retryBtn.click()
        CastE2eHarness.waitText(device, mismatchError)
        CastE2eHarness.waitText(device, retryLabel)
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun discoveredDevice_closedPort_showsConnectingThenRecovers() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)
        waitMainReady(device, ctx)

        val unreachable =
            CastDevice(
                id = "tv-e2e-closed-port",
                friendlyName = "Garage TV",
                host = "127.0.0.1",
                port = CastE2eHarness.closedLoopbackPort(),
            )
        val discovery = CastController.discovery(ctx)
        discovery.localNetworkBlockedMutable.value = false
        discovery.devicesMutable.value = listOf(unreachable)

        CastE2eHarness.waitText(device, unreachable.friendlyName).click()
        CastE2eHarness.waitText(
            device,
            ctx.getString(R.string.cast_connecting_to, unreachable.friendlyName),
        )
        // After bounded retries fail, the header returns to Televisions and controller resets to Idle.
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        assertTrue(
            "controller should return to Idle after unreachable connect",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                CastController.sessionState.value.phase == ClientPhase.Idle &&
                    !CastController.isConnecting.value
            },
        )
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun connectionFailureStates_renderEveryFailureMessageAndConditionalRetry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)
        waitMainReady(device, ctx)

        val retryLabel = ctx.getString(R.string.cast_retry)
        val tv =
            CastDevice(
                id = "tv-e2e-failures",
                friendlyName = "Lounge TV",
                host = "127.0.0.1",
                port = 49_010,
            )
        CastController.deviceMutable.value = tv
        val expected =
            listOf(
                ClientFailure.Unreachable to R.string.cast_connect_lost,
                ClientFailure.CodeRejected to R.string.cast_pair_rejected,
                ClientFailure.StreamRefused to R.string.cast_mirror_negotiation_failed,
                ClientFailure.Protocol to R.string.cast_protocol_error,
            )
        for ((failure, stringRes) in expected) {
            CastController.sessionStateMutable.value =
                ClientState(
                    phase = ClientPhase.Failed,
                    failure = failure,
                )
            CastE2eHarness.waitText(device, ctx.getString(stringRes))
            CastE2eHarness.waitText(device, retryLabel)
        }

        // Without a connected device, fallback protocol error renders with no Try again button.
        CastController.deviceMutable.value = null
        CastController.sessionStateMutable.value = ClientState(phase = ClientPhase.Failed)
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_protocol_error))
        CastE2eHarness.waitGone(device, retryLabel, CastE2eHarness.SHORT_TIMEOUT_MS)
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun pairingFlow_inlineCard_filtersNonDigits_wrongPinCountdown_rotatesCode_pairsAndDisconnects() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val peer =
            LoopbackTvPeer(
                receiverId = "tv-e2e-inline-1",
                receiverName = "Living Room TV",
                codes = listOf(LoopbackTvPeer.DEFAULT_CODE, LoopbackTvPeer.ROTATED_CODE),
            )
        try {
            val device = CastE2eHarness.launchMain(instrumentation)
            waitMainReady(device, ctx)

            val discovery = CastController.discovery(ctx)
            discovery.localNetworkBlockedMutable.value = false
            discovery.devicesMutable.value =
                listOf(
                    CastDevice(
                        id = peer.receiverId,
                        friendlyName = peer.receiverName,
                        host = "127.0.0.1",
                        port = peer.port,
                    ),
                )
            CastE2eHarness.waitText(device, peer.receiverName).click()

            val pairLabel = ctx.getString(R.string.cast_pair_submit)
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pairing_with, peer.receiverName))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_title, peer.receiverName))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_hint))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_code_label))
            assertTrue(
                "Pair must start disabled",
                !CastE2eHarness.isControlEnabled(CastE2eHarness.waitText(device, pairLabel)),
            )

            // Non-digits are filtered and < 6 digits keep Pair disabled.
            CastE2eHarness.setPairCode(device, "12a3")
            assertTrue(
                "Pair must stay disabled for filtered short input",
                CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                    device
                        .findObject(By.text(pairLabel))
                        ?.let(CastE2eHarness::isControlEnabled) == false
                },
            )

            // Wrong PIN #1 -> 2 attempts left (plural) and field clears.
            submitCode(device, "000000", pairLabel)
            CastE2eHarness.waitText(device, ctx.resources.getQuantityString(R.plurals.cast_pair_attempts, 2, 2))
            assertTrue(
                "Pair must disable after clearing submitted code",
                CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                    device
                        .findObject(By.text(pairLabel))
                        ?.let(CastE2eHarness::isControlEnabled) == false
                },
            )

            // Wrong PIN #2 -> 1 attempt left (singular).
            submitCode(device, "111111", pairLabel)
            CastE2eHarness.waitText(device, ctx.resources.getQuantityString(R.plurals.cast_pair_attempts, 1, 1))

            // Wrong PIN #3 -> TV rotates code and displays new-code notice.
            submitCode(device, "222222", pairLabel)
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_new_code))

            // Keep MainActivity in front rather than launching system MediaProjection consent dialog.
            CastController.pendingMirror = false
            submitCode(device, LoopbackTvPeer.ROTATED_CODE, pairLabel)

            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_connected_to, peer.receiverName))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_status_ready))
            val startMirrorBtn = CastE2eHarness.waitText(device, ctx.getString(R.string.cast_start_mirroring))
            assertTrue(
                "Mirror my screen should be enabled when connected",
                CastE2eHarness.isControlEnabled(startMirrorBtn),
            )
            assertNotNull(
                "pairing key should be persisted in CastPrefs",
                runBlocking { CastPrefs.deviceKey(ctx, peer.receiverId) },
            )

            // Disconnect tears down the session and returns cleanly to Televisions.
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_disconnect)).click()
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
            CastE2eHarness.waitGone(device, ctx.getString(R.string.cast_status_ready), CastE2eHarness.SHORT_TIMEOUT_MS)
            assertNull(device.findObject(By.text(ctx.getString(R.string.cast_disconnect))))
            assertEquals(ctx.packageName, device.currentPackageName)
        } finally {
            peer.close()
        }
    }

    @Test
    fun mirrorStatusCard_negotiating_mirroring_stopMirroring_andDegradedFailure() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val peer =
            LoopbackTvPeer(
                receiverId = "tv-e2e-mirror-card",
                receiverName = "Studio TV",
            )
        try {
            val target =
                CastDevice(
                    id = peer.receiverId,
                    friendlyName = peer.receiverName,
                    host = "127.0.0.1",
                    port = peer.port,
                )
            CastController.connect(ctx, target, thenMirror = false)
            assertTrue(
                "controller did not reach AwaitingCode",
                CastE2eHarness.pollUntil { CastController.sessionState.value.phase == ClientPhase.AwaitingCode },
            )
            CastController.submitPairCode(ctx, LoopbackTvPeer.DEFAULT_CODE)
            assertTrue(
                "controller did not reach Paired",
                CastE2eHarness.pollUntil { CastController.sessionState.value.phase == ClientPhase.Paired },
            )

            val device = CastE2eHarness.launchMain(instrumentation)
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_connected_to, peer.receiverName))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_status_ready))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_start_mirroring))

            // Negotiating state shows Starting. and Stop mirroring.
            CastController.mirrorPhaseMutable.value = MirrorPhase.Negotiating
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_status_starting))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_stop_mirroring))

            // Active Mirroring state shows Mirroring your screen and Stop mirroring.
            CastController.mirrorPhaseMutable.value = MirrorPhase.Mirroring
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_status_mirroring))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_stop_mirroring)).click()

            // Clicking Stop mirroring returns to Ready to mirror while staying connected.
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_status_ready))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_start_mirroring))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_connected_to, peer.receiverName))

            // Failed mirror state with audio + video degradation notices and failure message.
            val udpFailure = ctx.getString(R.string.cast_mirror_udp_failed)
            CastController.degradationMutable.value =
                MirrorDegradation(
                    audioUnavailable = true,
                    videoUnavailable = true,
                )
            CastController.failureMutable.value = udpFailure
            CastController.mirrorPhaseMutable.value = MirrorPhase.Failed
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_status_failed))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_mirror_audio_degraded))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_mirror_video_degraded))
            CastE2eHarness.waitText(device, udpFailure)

            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_disconnect)).click()
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
            assertEquals(ctx.packageName, device.currentPackageName)
        } finally {
            peer.close()
        }
    }

    private fun waitMainReady(
        device: UiDevice,
        ctx: Context,
    ) {
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        CastE2eHarness.waitAny(
            device,
            ctx.getString(R.string.cast_searching),
            ctx.getString(R.string.cast_no_devices),
            ctx.getString(R.string.cast_local_network_blocked),
        )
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
                device.findObject(By.text(pairLabel))?.let(CastE2eHarness::isControlEnabled) == true
            },
        )
        CastE2eHarness.waitText(device, pairLabel).click()
    }

    private companion object {
        const val UNSUPPORTED_PROTOCOL_VERSION = 999
    }
}
