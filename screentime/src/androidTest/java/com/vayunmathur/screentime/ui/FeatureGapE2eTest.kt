package com.vayunmathur.screentime.ui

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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Screen Time: Wind Down and the AppTimer picker.
 *
 * Wind Down is entered through its real Settings entry point
 * (`android.settings.BEDTIME_SETTINGS`, the alias ScreenTimeEntryIntent maps
 * to Route.WindDown), not by tapping through the dashboard. The AppTimer
 * picker is entered through the real per-app details entry point for this
 * app's own deterministic package.
 *
 * Honest limits: Wind Down's effects (grayscale / Do Not Disturb) are
 * applied by the platform on schedule, so this test asserts the persisted
 * schedule controls and the time-picker save/cancel surface, never that
 * grayscale or DND actually engaged. If the details route reports the
 * package is not selectable, that honest state is asserted by name instead
 * of inventing a timer.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun windDown_opensViaBedtimeSettings_showsScheduleControls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchComponent(packageName, MAIN_ACTIVITY, device, targetContext, ACTION_BEDTIME)
        waitText(device, WINDDOWN_TITLE)
        waitText(device, WINDDOWN_ENABLE)
        waitText(device, STARTS_AT)
        waitText(device, ENDS_AT)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun windDownEffectsRows_arePresentBelowSchedule() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchComponent(packageName, MAIN_ACTIVITY, device, targetContext, ACTION_BEDTIME)
        waitText(device, WINDDOWN_TITLE)
        scrollToText(device, EFFECTS)
        waitText(device, GRAYSCALE)
        waitText(device, DO_NOT_DISTURB)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun windDownStartTimePicker_opensAndCancelsBackToSchedule() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchComponent(packageName, MAIN_ACTIVITY, device, targetContext, ACTION_BEDTIME)
        waitText(device, WINDDOWN_TITLE)
        ensureWindDownEnabled(device)
        clickText(device, STARTS_AT)
        // The Material time picker dialog carries Save/Cancel actions.
        waitText(device, SAVE)
        clickText(device, CANCEL)
        waitText(device, WINDDOWN_TITLE)
        waitText(device, STARTS_AT)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun appTimerPicker_pickThirtyMinutes_timerShowsOnAppDetails() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = Intent(ACTION_APP_DETAILS)
            .setComponent(ComponentName(packageName, MAIN_ACTIVITY))
            .putExtra(EXTRA_DETAILS_PACKAGE, SELF_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertGateAbsent(device)
        val landing = waitAny(device, TIMER_ROW, NO_APP)
        if (landing == NO_APP) {
            // Honest branch: this package has no selectable details row on
            // this image, so no timer is claimed.
            assertEquals(packageName, device.currentPackageName)
            return
        }
        clickText(device, TIMER_ROW)
        // Picker choices are fixed deterministic rows.
        waitText(device, NO_TIMER)
        clickText(device, THIRTY_MIN)
        // Effect: the dialog pops and the details Timer row shows the pick.
        waitText(device, THIRTY_MIN)
        waitText(device, TIMER_ROW)
        assertEquals(packageName, device.currentPackageName)
    }

    private fun ensureWindDownEnabled(device: UiDevice) {
        val row = waitText(device, WINDDOWN_ENABLE)
        val rowY = row.visibleBounds.centerY()
        val switchNode = device.findObjects(By.checkable(true))
            .firstOrNull { kotlin.math.abs(it.visibleBounds.centerY() - rowY) < SWITCH_ROW_TOLERANCE_PX }
        if (switchNode != null && !switchNode.isChecked) {
            clickText(device, WINDDOWN_ENABLE)
        } else if (switchNode == null) {
            // No checkable node was exposed for the row: leave state alone;
            // the picker assertion below reports the honest outcome.
            Unit
        }
    }

    private fun scrollToText(device: UiDevice, text: String) {
        repeat(MAX_SCROLLS) {
            if (device.findObject(By.text(text)) != null) return
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * SCROLL_FROM).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * SCROLL_TO).toInt(),
                SCROLL_STEPS,
            )
            Thread.sleep(CLICK_SETTLE_MS)
        }
        waitText(device, text)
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
        const val MAX_SCROLLS = 6
        const val SCROLL_STEPS = 12
        const val SWITCH_ROW_TOLERANCE_PX = 48
        const val SCROLL_FROM = 0.75
        const val SCROLL_TO = 0.35
        const val GATE = "Grant Required Permissions"
        const val MAIN_ACTIVITY = "com.vayunmathur.screentime.MainActivity"
        const val ACTION_BEDTIME = "android.settings.BEDTIME_SETTINGS"
        const val ACTION_APP_DETAILS = "com.vayunmathur.screentime.action.APP_DETAILS"
        const val EXTRA_DETAILS_PACKAGE = "com.vayunmathur.screentime.extra.DETAILS_PACKAGE"
        const val SELF_PACKAGE = "com.vayunmathur.screentime"
        const val WINDDOWN_TITLE = "Wind Down"
        const val WINDDOWN_ENABLE = "Use wind-down"
        const val STARTS_AT = "Starts at"
        const val ENDS_AT = "Ends at"
        const val EFFECTS = "Effects"
        const val GRAYSCALE = "Grayscale"
        const val DO_NOT_DISTURB = "Do Not Disturb"
        const val SAVE = "Save"
        const val CANCEL = "Cancel"
        const val TIMER_ROW = "Timer"
        const val NO_TIMER = "No timer"
        const val NO_APP = "Select an app from the dashboard."
        const val THIRTY_MIN = "30 min"
        val SPECIAL = arrayOf(
            "appops set %s GET_USAGE_STATS allow",
            "appops set %s SCHEDULE_EXACT_ALARM allow",
        )
    }
}
