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
 * Comprehensive effect e2e for Cast.
 *
 * Real strings from cast strings.xml / CastContent.kt: heading "Televisions",
 * empty "No televisions found" + hint, scanning "Searching for televisions.",
 * pairing card "Pair with %1$s" / "Enter the 6-digit code shown on your TV." /
 * label "Code from your TV" / submit "Pair" (disabled until 6 digits).
 * Streaming/pairing needs a real TV peer, so the peer tests assert the honest
 * no-device state instead of faking a stream.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun deviceList_rendersEmptyOrDevices_effect() {
        val device = launchApp()
        waitText(device, "Televisions")
        val state = waitAny(
            device,
            "No televisions found",
            "Searching for televisions.",
            "Local network access is off",
        )
        if (state == "No televisions found") {
            waitText(device, "Open MA Cast on a TV on the same Wi-Fi network.")
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun connectAction_opensPairingOrAssertsPeerState() {
        val device = launchApp()
        waitText(device, "Televisions")
        // If a real device row exists it sits below the heading; tapping it must
        // surface connecting/pairing content. Headless there is normally none.
        val noDevices = device.wait(Until.findObject(By.text("No televisions found")), SHORT_MS)
        val scanning = device.findObject(By.text("Searching for televisions."))
        if (noDevices == null && scanning == null) {
            // A device may be present: tap the first clickable row below heading.
            val clickables = device.findObjects(By.clickable(true))
            if (clickables.size > 1) {
                clickables[1].click()
                Thread.sleep(800)
                waitAny(
                    device,
                    "Code from your TV",
                    "Enter the 6-digit code shown on your TV.",
                    "Connecting to",
                    "Pairing with",
                    "Could not reach",
                    "Televisions",
                )
                // If the pair card is up, the invalid/short-code effect is local:
                // Pair stays disabled until six digits are entered.
                val pair = device.findObject(By.text("Pair"))
                if (pair != null && device.findObject(By.text("Code from your TV")) != null) {
                    assertTrue("Pair must stay disabled for an empty/short code", !pair.isEnabled)
                    val fields = device.findObjects(By.clazz("android.widget.EditText"))
                    assertTrue(fields.isNotEmpty())
                    fields.first().click()
                    fields.first().setText("12")
                    Thread.sleep(500)
                    val pairAfter = device.findObject(By.text("Pair"))
                    assertNotNull(pairAfter)
                    assertTrue("Pair must stay disabled for a 2-digit code", !pairAfter!!.isEnabled)
                }
                return
            }
        }
        // No peer: the pairing screen cannot appear — that absence is asserted
        // explicitly by peerRequired_noDevicePairingState below.
        assertNotNull(noDevices ?: scanning)
    }

    @Test
    fun peerRequired_noDevicePairingState() {
        val device = launchApp()
        waitText(device, "Televisions")
        val state = waitAny(
            device,
            "No televisions found",
            "Searching for televisions.",
            "Local network access is off",
        )
        // Honest peer-required effect: no pair-code field and no enabled Pair
        // action can exist without a TV peer showing a code.
        assertNull(
            "pair code field appeared without a peer device",
            device.findObject(By.text("Code from your TV")),
        )
        val pair = device.findObject(By.text("Pair"))
        assertTrue("Pair action must be absent or disabled without a peer", pair == null || !pair.isEnabled)
        assertTrue(state.isNotEmpty())
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun peerRequired_streamingNeedsPeer_assertsSearchingOrNoDevices() {
        val device = launchApp()
        waitText(device, "Televisions")
        // No stream can start: mirror action must not claim mirroring.
        assertNull(device.findObject(By.text("Mirroring your screen")))
        assertNull(device.findObject(By.text("Stop mirroring")))
        waitAny(device, "No televisions found", "Searching for televisions.", "Local network access is off")
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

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
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return o!!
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
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 5_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
