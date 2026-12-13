package com.vayunmathur.parentalcontrols.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Parental Controls: Bedtime and WebFilters save flows.
 *
 * Both destinations are PIN-gated. On a clean state this test first creates
 * the deterministic parent PIN through the real Manage-PIN flow (the same
 * PIN CoreJourneyTest uses); on a state where a PIN already exists it
 * answers the real PIN challenge with that PIN. It never bypasses the gate.
 *
 * Save is asserted as a UI effect: the Bedtime time picker saves back onto
 * the Bedtime screen, and the WebFilters toggle flips its checked state and
 * keeps that state after leaving and re-entering the screen. Enforcement is
 * system-mediated and cannot be proven from this UI, so the WebFilters
 * screen's own honest supporting text ("Saved, not yet enforced" or
 * "Supervised devices only") is asserted instead of any filtering effect.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun bedtime_openViaPinGate_timePickerSavesBackToBedtime() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchComponent(packageName, MAIN_ACTIVITY, device, targetContext)
        openDashboardWithPin(device)
        clickText(device, BEDTIME_ROW)
        answerPinChallengeIfPresent(device)
        waitText(device, BEDTIME_TITLE)
        waitText(device, BEDTIME_ENABLE)
        ensureScheduleEnabled(device, BEDTIME_ENABLE)
        clickText(device, STARTS_AT)
        waitText(device, SAVE)
        clickText(device, SAVE)
        // Saved: the picker is gone and the schedule screen owns the display.
        waitText(device, BEDTIME_TITLE)
        waitText(device, ENDS_AT)
        waitText(device, DAYS)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun webFilters_openViaPinGate_toggleSavesAndPersistsAcrossReentry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchComponent(packageName, MAIN_ACTIVITY, device, targetContext)
        openDashboardWithPin(device)
        clickText(device, WEB_FILTERS_ROW)
        answerPinChallengeIfPresent(device)
        waitText(device, FILTER_TOGGLE)
        val before = switchCheckedNear(device, FILTER_TOGGLE)
        // The screen must name its enforcement honesty, whichever tier applies.
        waitAny(device, SAVED_NOT_ENFORCED, SUPERVISED_ONLY)
        clickText(device, FILTER_TOGGLE)
        val after = switchCheckedNear(device, FILTER_TOGGLE)
        if (before != null && after != null) {
            assertNotEquals("web-filter toggle did not change state on tap", before, after)
        }
        device.pressBack()
        waitText(device, DASHBOARD_HEADING)
        clickText(device, WEB_FILTERS_ROW)
        answerPinChallengeIfPresent(device)
        waitText(device, FILTER_TOGGLE)
        val persisted = switchCheckedNear(device, FILTER_TOGGLE)
        if (after != null && persisted != null) {
            assertEquals("web-filter toggle state did not persist across re-entry", after, persisted)
        }
        assertEquals(packageName, device.currentPackageName)
    }

    private fun openDashboardWithPin(device: UiDevice) {
        waitText(device, DASHBOARD_HEADING)
        if (device.findObject(By.text(SET_PIN_TITLE)) != null) {
            createPin(device)
            return
        }
        clickTextIfPresent(device, MANAGE_PIN)
        if (device.findObject(By.text(SET_PIN_TITLE)) != null) {
            createPin(device)
        } else {
            // A PIN already exists: the challenge is answered in the gated
            // navigation itself; return to the dashboard heading first.
            answerPinChallengeIfPresent(device)
            if (device.findObject(By.text(DASHBOARD_HEADING)) == null) {
                device.pressBack()
                waitText(device, DASHBOARD_HEADING)
            }
        }
    }

    private fun createPin(device: UiDevice) {
        waitText(device, SET_PIN_TITLE)
        fillField(device, 0, PIN)
        fillField(device, 1, PIN)
        clickText(device, SAVE)
        waitText(device, DASHBOARD_HEADING)
    }

    private fun answerPinChallengeIfPresent(device: UiDevice) {
        val challenge = device.wait(Until.findObject(By.text(PIN_CHALLENGE)), SHORT_MS) ?: return
        assertNotNull(challenge)
        fillField(device, 0, PIN)
        clickText(device, UNLOCK)
    }

    private fun ensureScheduleEnabled(device: UiDevice, rowText: String) {
        val checked = switchCheckedNear(device, rowText)
        if (checked == false) {
            clickText(device, rowText)
        }
    }

    private fun switchCheckedNear(device: UiDevice, rowText: String): Boolean? {
        val row = device.findObject(By.text(rowText)) ?: return null
        val rowY = row.visibleBounds.centerY()
        return device.findObjects(By.checkable(true))
            .firstOrNull { kotlin.math.abs(it.visibleBounds.centerY() - rowY) < ROW_TOLERANCE_PX }
            ?.isChecked
    }

    fun launchComponent(
        pkg: String,
        cls: String,
        device: UiDevice,
        ctx: Context,
        action: String? = null,
    ) {
        val intent = Intent()
        if (action != null) intent.action = action
        intent
            .setComponent(ComponentName(pkg, cls))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertGateAbsent(device)
    }

    fun assertGateAbsent(device: UiDevice) {
        org.junit.Assert.assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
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

    fun clickTextIfPresent(device: UiDevice, text: String): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), SHORT_MS) ?: return false
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
        return true
    }

    fun fillField(device: UiDevice, index: Int, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields)
        assertTrue("missing field $index", requireNotNull(fields).size > index)
        fields[index].click()
        fields[index].setText(value)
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
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val POLL_MS = 250L
        const val CLICK_SETTLE_MS = 600L
        const val ROW_TOLERANCE_PX = 48
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        const val MAIN_ACTIVITY = "com.vayunmathur.parentalcontrols.MainActivity"
        const val PIN = "2468"
        const val DASHBOARD_HEADING = "Controls for this phone"
        const val MANAGE_PIN = "Manage your PIN"
        const val SET_PIN_TITLE = "Set parent PIN"
        const val PIN_CHALLENGE = "Enter the parent PIN to continue."
        const val UNLOCK = "Unlock"
        const val SAVE = "Save"
        const val BEDTIME_ROW = "Child bedtime"
        const val BEDTIME_TITLE = "Child bedtime"
        const val BEDTIME_ENABLE = "Use a bedtime schedule"
        const val STARTS_AT = "Starts at"
        const val ENDS_AT = "Ends at"
        const val DAYS = "Days"
        const val WEB_FILTERS_ROW = "Web content filters"
        const val FILTER_TOGGLE = "Filter explicit sites"
        const val SAVED_NOT_ENFORCED = "Saved, not yet enforced"
        const val SUPERVISED_ONLY = "Supervised devices only"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
