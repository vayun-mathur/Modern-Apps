package com.vayunmathur.things.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Things: the ScalePicker (Route.ScalePickerDialog).
 *
 * The bottle picker is already covered (ThingsAddTest /
 * ComprehensiveE2eTest); the scale picker was not driven on its own. This
 * test mirrors ThingsAddTest's launch/grant/polling style exactly.
 *
 * Honest limit: pairing needs a physical MA-Scale / Renpho / Qingniu scale
 * over BLE, which an emulator does not have. The test therefore asserts the
 * real picker surface and its honest scan state ("Searching…" or
 * "No devices found"), dismisses back to the Devices screen, and never
 * claims a scale was paired.
 *
 * UiDevice polling, not compose-test (see ThingsAddTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun scalePicker_opensFromDevices_showsHonestScanState_andDismisses() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        requireNotNull(intent).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK,
        )
        targetContext.startActivity(intent)
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        waitText(device, NO_DEVICES)
        clickText(device, ADD_DEVICE)
        waitText(device, CONNECT_BOTTLE)
        waitText(device, CONNECT_SCALE)
        clickText(device, CONNECT_SCALE)
        waitText(device, PICKER_TITLE)
        // Honest scan state: searching, no scale found, or a real scale row.
        // Only the first two are expected without hardware; either proves
        // the picker is live rather than a dead dialog.
        val scanState = waitAny(device, SEARCHING, NO_DEVICES_FOUND)
        assertTrue(
            "scale picker settled into an unexpected state: $scanState",
            scanState == SEARCHING || scanState == NO_DEVICES_FOUND,
        )
        device.pressBack()
        waitText(device, CONNECT_SCALE)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun devicesScreen_scaleEntryPresentAlongsideBottle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        requireNotNull(intent).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK,
        )
        targetContext.startActivity(intent)
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        waitText(device, NO_DEVICES)
        clickText(device, ADD_DEVICE)
        waitText(device, CONNECT_SCALE)
        waitText(device, CONNECT_BOTTLE)
        assertEquals(packageName, device.currentPackageName)
    }

    fun waitText(device: UiDevice, text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return requireNotNull(o)
    }

    fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(device: UiDevice, text: String) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: Exception) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val POLL_MS = 250L
        const val CLICK_SETTLE_MS = 600L
        const val GATE = "Grant Required Permissions"
        const val NO_DEVICES = "No devices added"
        const val ADD_DEVICE = "Add device"
        const val CONNECT_BOTTLE = "Connect new water bottle"
        const val CONNECT_SCALE = "Connect new scale"
        const val PICKER_TITLE = "Select a device"
        const val SEARCHING = "Searching…"
        const val NO_DEVICES_FOUND = "No devices found"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
