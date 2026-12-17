package com.vayunmathur.cast.tv.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Cast TV: Pairing -> Failed via wrong code, Connected.
 *
 * Mirrors FullE2eTest (UiDevice polling, explicit leanback MainActivity
 * component, gate-absent launch). Honest limits, named in the tests:
 * - Wrong code is typed on the PHONE, never on this TV. PairingScreen has
 *   no input (see its doc: "there is no input on this screen"), so a
 *   wrong-code -> Failed transition cannot be driven from the TV UI at
 *   all. It needs a LAN peer performing the :cast:protocol handshake
 *   (PEER_REQUIRED / LAN_REQUIRED — the real wrong-version -> "Stream
 *   stopped" handshake lives in CastTvPairingE2eTest). From this UI the
 *   honest assertion is: Ready shows, no code field exists, and neither
 *   Pairing nor Failed is claimed without a peer.
 * - Connected ("Connected to …") likewise requires a paired peer; with
 *   none, the receiver honestly stays on "Ready to receive".
 * No connected/failed success is faked.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun peerRequired_wrongCode_tvUiHasNoCodeEntry_pairingNotClaimed() {
        val device = launchReceiver()
        waitText(device, READY_TITLE)
        // The TV UI allows no wrong-code entry: there is no text field on
        // the ready screen, and the pairing screen (peer-only) is absent.
        assertTrue(
            "TV ready screen unexpectedly offered code entry; wrong code is phone-side only",
            device.findObjects(By.clazz("android.widget.EditText")).isEmpty(),
        )
        assertNull(
            "pairing title appeared without a peer (PEER_REQUIRED)",
            device.findObject(By.text(PAIR_TITLE)),
        )
        assertNull(
            "failed state claimed without a peer handshake (LAN_REQUIRED for a real bad connect)",
            device.findObject(By.text(STREAM_FAILED)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun connected_honestNotConnectedWithoutPeer_staysReady() {
        val device = launchReceiver()
        waitText(device, READY_TITLE)
        waitText(device, HOWTO_STEP1)
        assertNull(
            "connected state claimed without a paired peer (PEER_REQUIRED)",
            device.findObject(By.textContains(CONNECTED_PREFIX)),
        )
        assertNull(
            "mirroring state claimed without a peer (PEER_REQUIRED)",
            device.findObject(By.textContains(RECEIVING_PREFIX)),
        )
        // Still honestly ready for a real phone to pair.
        waitText(device, READY_TITLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun failed_honestNotFailedWithoutBadPeer_staysReady() {
        val device = launchReceiver()
        waitText(device, READY_TITLE)
        assertNull(
            "Stream stopped claimed without a bad peer connect (LAN_REQUIRED)",
            device.findObject(By.text(STREAM_FAILED)),
        )
        assertNull(
            "decoder failure claimed on the idle receiver",
            device.findObject(By.text(NO_DECODER)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchReceiver(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        // Leanback-only launcher entry: address the exported host explicitly.
        val intent = Intent(Intent.ACTION_MAIN)
            .setComponent(ComponentName(pkg, MAIN_ACTIVITY_CLASS))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        assertNotNull(
            "receiver ready screen never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(READY_TITLE)), TIMEOUT_MS),
        )
        return device
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
                // Not headlessly grantable; content assertions report it.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report it.
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val MAIN_ACTIVITY_CLASS = "com.vayunmathur.cast.tv.MainActivity"
        const val READY_TITLE = "Ready to receive"
        const val PAIR_TITLE = "Enter this code on your phone"
        const val STREAM_FAILED = "Stream stopped"
        const val NO_DECODER = "No H.264, H.265 or AV1 video decoder"
        const val CONNECTED_PREFIX = "Connected to"
        const val RECEIVING_PREFIX = "Receiving from"
        const val HOWTO_STEP1 = "Open Cast on the same Wi-Fi"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
