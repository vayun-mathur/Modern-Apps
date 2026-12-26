package com.vayunmathur.cast.ui

import android.content.ComponentName
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.cast.R
import com.vayunmathur.cast.platform.FormFactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Cast TV: Pairing -> Failed via wrong code, Connected.
 *
 * `MainActivity` routes to `TvNavigation` only when [FormFactor.isTv] is true; on phone
 * form factors (`Medium_Phone`), these TV-launcher tests skip cleanly via `assumeTrue`
 * while the loopback receiver tests in [CastReceiverLoopbackE2eTest] and [MirrorDeviceTest]
 * exercise `ReceiverController` and `MirrorActivity` on phone directly.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class TvFeatureGapE2eTest {
    @Test
    fun peerRequired_wrongCode_tvUiHasNoCodeEntry_pairingNotClaimed() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val device = launchReceiver()
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_ready_title))
        assertTrue(
            "TV ready screen unexpectedly offered code entry; wrong code is phone-side only",
            device.findObjects(By.clazz("android.widget.EditText")).isEmpty(),
        )
        assertNull(
            "pairing title appeared without a peer (PEER_REQUIRED)",
            device.findObject(By.text(ctx.getString(R.string.tv_pair_title))),
        )
        assertNull(
            "failed state claimed without a peer handshake (LAN_REQUIRED for a real bad connect)",
            device.findObject(By.text(ctx.getString(R.string.tv_stream_failed))),
        )
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun connected_honestNotConnectedWithoutPeer_staysReady() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val device = launchReceiver()
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_ready_title))
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_howto_step1_title))
        assertNull(
            "connected state claimed without a paired peer (PEER_REQUIRED)",
            device.findObject(By.textContains(CONNECTED_PREFIX)),
        )
        assertNull(
            "mirroring state claimed without a peer (PEER_REQUIRED)",
            device.findObject(By.textContains(RECEIVING_PREFIX)),
        )
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_ready_title))
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun failed_honestNotFailedWithoutBadPeer_staysReady() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val device = launchReceiver()
        CastE2eHarness.waitText(device, ctx.getString(R.string.tv_ready_title))
        assertNull(
            "Stream stopped claimed without a bad peer connect (LAN_REQUIRED)",
            device.findObject(By.text(ctx.getString(R.string.tv_stream_failed))),
        )
        assertNull(
            "decoder failure claimed on the idle receiver",
            device.findObject(By.text(ctx.getString(R.string.tv_no_decoder))),
        )
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    private fun launchReceiver(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        assumeTrue(
            "TV form factor required (FormFactor.isTv is false on phone)",
            FormFactor.isTv(ctx),
        )
        val device = UiDevice.getInstance(instrumentation)
        val pkg = ctx.packageName
        CastE2eHarness.grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent =
            Intent(Intent.ACTION_MAIN)
                .setComponent(ComponentName(pkg, MAIN_ACTIVITY_CLASS))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull(
            "permission gate showing",
            device.wait(
                Until.findObject(By.text(CastE2eHarness.PERMISSION_GATE_TITLE)),
                CastE2eHarness.GATE_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "receiver ready screen never appeared; the app may have crashed on launch",
            device.wait(
                Until.findObject(By.text(ctx.getString(R.string.tv_ready_title))),
                CastE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        return device
    }

    private companion object {
        const val MAIN_ACTIVITY_CLASS = "com.vayunmathur.cast.MainActivity"
        const val CONNECTED_PREFIX = "Connected to"
        const val RECEIVING_PREFIX = "Receiving from"
    }
}
