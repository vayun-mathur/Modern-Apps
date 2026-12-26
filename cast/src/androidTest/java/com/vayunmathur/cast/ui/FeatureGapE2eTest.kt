package com.vayunmathur.cast.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import com.vayunmathur.cast.R
import com.vayunmathur.cast.domain.CastDevice
import com.vayunmathur.cast.platform.CastController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Cast: pairing screen from device select.
 *
 * Covers both the honest no-peer gate (no pair card or mirroring controls shown when no
 * receiver is on the LAN) and deterministic device-select -> pair card validation against
 * a real loopback `:cast:protocol` receiver. Uses `R.string.*` directly so selectors stay
 * exact (including non-breaking hyphens in `cast_no_devices_hint` and `cast_pair_hint`).
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun peerRequired_pairingScreenFromDeviceSelect_noPeerShowsHonestGate() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)

        val noDevices = ctx.getString(R.string.cast_no_devices)
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        val state =
            CastE2eHarness.waitAny(
                device,
                noDevices,
                ctx.getString(R.string.cast_searching),
                ctx.getString(R.string.cast_local_network_blocked),
            )
        if (state == noDevices) {
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_no_devices_hint))
        }
        assertNull(
            "pair code field appeared without a peer device (PEER_REQUIRED)",
            device.findObject(By.text(ctx.getString(R.string.cast_pair_code_label))),
        )
        val pair = device.findObject(By.text(ctx.getString(R.string.cast_pair_submit)))
        assertTrue(
            "Pair action must be absent or disabled without a peer",
            pair == null || !CastE2eHarness.isControlEnabled(pair),
        )
        assertNull(device.findObject(By.text(ctx.getString(R.string.cast_status_mirroring))))
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun pairingScreenFromDeviceSelect_shortCodeKeepsPairDisabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val peer =
            LoopbackTvPeer(
                receiverId = "tv-e2e-feature-gap",
                receiverName = "Den TV",
            )
        try {
            val device = CastE2eHarness.launchMain(instrumentation)
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
            CastE2eHarness.waitAny(
                device,
                ctx.getString(R.string.cast_no_devices),
                ctx.getString(R.string.cast_searching),
                ctx.getString(R.string.cast_local_network_blocked),
            )

            // Inject the deterministic loopback peer into the live discovery list and select it.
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
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_title, peer.receiverName))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_hint))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_code_label))

            val pairBefore = CastE2eHarness.waitText(device, pairLabel)
            assertTrue("Pair must stay disabled for an empty code", !CastE2eHarness.isControlEnabled(pairBefore))

            CastE2eHarness.setPairCode(device, SHORT_CODE)
            assertTrue(
                "Pair must stay disabled for a short code ($SHORT_CODE)",
                CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                    val btn = device.findObject(By.text(pairLabel))
                    btn != null && !CastE2eHarness.isControlEnabled(btn)
                },
            )
            assertNotNull(device.findObject(By.text(pairLabel)))
            assertEquals(ctx.packageName, device.currentPackageName)
        } finally {
            peer.close()
        }
    }

    private companion object {
        const val SHORT_CODE = "12"
    }
}
