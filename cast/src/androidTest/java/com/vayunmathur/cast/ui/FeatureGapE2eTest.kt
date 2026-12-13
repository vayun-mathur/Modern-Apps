package com.vayunmathur.cast.ui

import android.app.UiAutomation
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
 * Feature-gap e2e for Cast: pairing screen from device select.
 *
 * Mirrors ComprehensiveEffectE2eTest (UiDevice polling, launcher intent,
 * gate-absent launch). Pairing is PEER_REQUIRED: the pair card
 * ("Pair with …" / "Enter the 6-digit code shown on your TV." /
 * "Code from your TV" / "Pair") only exists after tapping a real TV row
 * discovered over mDNS on the same Wi-Fi. With no peer, the honest state
 * is "No televisions found" (+ same-Wi-Fi hint) or "Searching for
 * televisions." — no code field and no enabled Pair action may appear,
 * and that absence is asserted explicitly rather than faking a pair.
 * The deterministic short code [SHORT_CODE] is only typed if a real peer
 * row is present; Pair must stay disabled until six digits are entered.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun peerRequired_pairingScreenFromDeviceSelect_noPeerShowsHonestGate() {
        val device = launchApp()
        waitText(device, DEVICES_HEADING)
        val state = waitAny(device, NO_DEVICES, SEARCHING, LOCAL_BLOCKED)
        if (state == NO_DEVICES) {
            waitText(device, NO_DEVICES_HINT)
        }
        assertNull(
            "pair code field appeared without a peer device (PEER_REQUIRED)",
            device.findObject(By.text(CODE_LABEL)),
        )
        val pair = device.findObject(By.text(PAIR))
        assertTrue("Pair action must be absent or disabled without a peer", pair == null || !pair.isEnabled)
        assertNull(device.findObject(By.text(MIRRORING)))
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun pairingScreenFromDeviceSelect_ifPeerPresent_shortCodeKeepsPairDisabled() {
        val device = launchApp()
        waitText(device, DEVICES_HEADING)
        val noDevices = device.wait(Until.findObject(By.text(NO_DEVICES)), SHORT_MS)
        val scanning = device.findObject(By.text(SEARCHING))
        val blocked = device.findObject(By.text(LOCAL_BLOCKED))
        if (noDevices != null || scanning != null || blocked != null) {
            // PEER_REQUIRED: no TV row to select headlessly. Assert the
            // honest gate exactly as the peerRequired test above does.
            assertNull(device.findObject(By.text(CODE_LABEL)))
            val pairGate = device.findObject(By.text(PAIR))
            assertTrue(pairGate == null || !pairGate.isEnabled)
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        // A real device row exists below the heading: select it.
        val clickables = device.findObjects(By.clickable(true))
        assertTrue("device present but no selectable row found", clickables.size > 1)
        clickables[1].click()
        Thread.sleep(800)
        waitAny(device, CODE_LABEL, PAIR_HINT, CONNECTING_PREFIX, PAIRING_PREFIX, COULD_NOT_REACH, DEVICES_HEADING)
        val pair = device.findObject(By.text(PAIR))
        if (pair != null && device.findObject(By.text(CODE_LABEL)) != null) {
            assertTrue("Pair must stay disabled for an empty code", !pair.isEnabled)
            val fields = device.findObjects(By.clazz("android.widget.EditText"))
            assertTrue("pairing card showed no code field", fields.isNotEmpty())
            fields.first().click()
            fields.first().setText(SHORT_CODE)
            Thread.sleep(500)
            val pairAfter = device.findObject(By.text(PAIR))
            assertNotNull(pairAfter)
            assertTrue("Pair must stay disabled for a $SHORT_CODE-length code", !pairAfter!!.isEnabled)
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchApp(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        return device
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            for (t in texts) device.findObject(By.textContains(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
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
        const val SHORT_MS = 5_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val SHORT_CODE = "12"
        const val DEVICES_HEADING = "Televisions"
        const val NO_DEVICES = "No televisions found"
        const val NO_DEVICES_HINT = "Open MA Cast on a TV on the same Wi-Fi network."
        const val SEARCHING = "Searching for televisions."
        const val LOCAL_BLOCKED = "Local network access is off"
        const val CODE_LABEL = "Code from your TV"
        const val PAIR_HINT = "Enter the 6-digit code shown on your TV."
        const val PAIR = "Pair"
        const val CONNECTING_PREFIX = "Connecting to"
        const val PAIRING_PREFIX = "Pairing with"
        const val COULD_NOT_REACH = "Could not reach"
        const val MIRRORING = "Mirroring your screen"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
