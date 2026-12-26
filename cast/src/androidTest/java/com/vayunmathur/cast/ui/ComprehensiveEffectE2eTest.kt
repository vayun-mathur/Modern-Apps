package com.vayunmathur.cast.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.cast.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for Cast.
 *
 * Uses exact string resources from `strings.xml` (including non-breaking hyphens in
 * `cast_no_devices_hint` and `cast_pair_hint`) so selectors never drift from production UI.
 * Streaming/pairing without a peer asserts the honest no-device state; deterministic
 * loopback peer pairing and dialog/mirror states are covered in [CastSenderE2eTest],
 * [CastDialogsE2eTest], and [CastReceiverLoopbackE2eTest].
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Before
    fun setUp() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun deviceList_rendersEmptyOrDevices_effect() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)

        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        val noDevices = ctx.getString(R.string.cast_no_devices)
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
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun connectAction_opensPairingOrAssertsPeerState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)

        val heading = ctx.getString(R.string.cast_devices_heading)
        val noDevicesLabel = ctx.getString(R.string.cast_no_devices)
        val searchingLabel = ctx.getString(R.string.cast_searching)
        val blockedLabel = ctx.getString(R.string.cast_local_network_blocked)
        val codeLabel = ctx.getString(R.string.cast_pair_code_label)
        val pairLabel = ctx.getString(R.string.cast_pair_submit)

        CastE2eHarness.waitText(device, heading)
        // If a real device row exists it sits below the heading; tapping it must
        // surface connecting/pairing content. Headless there is normally none.
        val noDevices = device.wait(Until.findObject(By.text(noDevicesLabel)), CastE2eHarness.SHORT_TIMEOUT_MS)
        val scanning = device.findObject(By.text(searchingLabel))
        val blocked = device.findObject(By.text(blockedLabel))
        if (noDevices == null && scanning == null && blocked == null) {
            // A device may be present: tap the first clickable row below heading.
            val clickables = device.findObjects(By.clickable(true))
            if (clickables.size > 1) {
                clickables[1].click()
                CastE2eHarness.waitAny(
                    device,
                    codeLabel,
                    ctx.getString(R.string.cast_pair_hint),
                    CONNECTING_PREFIX,
                    PAIRING_PREFIX,
                    COULD_NOT_REACH,
                    heading,
                )
                val pair = device.findObject(By.text(pairLabel))
                if (pair != null && device.findObject(By.text(codeLabel)) != null) {
                    assertTrue(
                        "Pair must stay disabled for an empty/short code",
                        !CastE2eHarness.isControlEnabled(pair),
                    )
                    CastE2eHarness.setPairCode(device, SHORT_CODE)
                    assertTrue(
                        "Pair must stay disabled for a 2-digit code",
                        CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                            val btn = device.findObject(By.text(pairLabel))
                            btn != null && !CastE2eHarness.isControlEnabled(btn)
                        },
                    )
                }
                return
            }
        }
        assertNotNull(noDevices ?: scanning ?: blocked)
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun peerRequired_noDevicePairingState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)

        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        val state =
            CastE2eHarness.waitAny(
                device,
                ctx.getString(R.string.cast_no_devices),
                ctx.getString(R.string.cast_searching),
                ctx.getString(R.string.cast_local_network_blocked),
            )
        assertNull(
            "pair code field appeared without a peer device",
            device.findObject(By.text(ctx.getString(R.string.cast_pair_code_label))),
        )
        val pair = device.findObject(By.text(ctx.getString(R.string.cast_pair_submit)))
        assertTrue(
            "Pair action must be absent or disabled without a peer",
            pair == null || !CastE2eHarness.isControlEnabled(pair),
        )
        assertTrue(state.isNotEmpty())
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun peerRequired_streamingNeedsPeer_assertsSearchingOrNoDevices() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)

        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        assertNull(device.findObject(By.text(ctx.getString(R.string.cast_status_mirroring))))
        assertNull(device.findObject(By.text(ctx.getString(R.string.cast_stop_mirroring))))
        CastE2eHarness.waitAny(
            device,
            ctx.getString(R.string.cast_no_devices),
            ctx.getString(R.string.cast_searching),
            ctx.getString(R.string.cast_local_network_blocked),
        )
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    private companion object {
        const val SHORT_CODE = "12"
        const val CONNECTING_PREFIX = "Connecting to"
        const val PAIRING_PREFIX = "Pairing with"
        const val COULD_NOT_REACH = "Could not reach"
    }
}
