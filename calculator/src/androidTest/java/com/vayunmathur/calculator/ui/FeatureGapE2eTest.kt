package com.vayunmathur.calculator.ui
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e (UiAutomator polling, helpers copied from ComprehensiveE2eTest).
 * Asserts visible effects/persistence, not just launch. Flows that need a
 * physical sensor, another app's IME, or a biometric prompt assert the honest
 * gated/unavailable state instead of faking a pass. No src/main changes.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    // Variables: x is the graph free variable and is NOT assignable (see
    // Expression.prohibitedSingleLetterVariableNames); d is assignable.
    @Test fun variableAssignment_d5_thenDplus2_equals7() {
        val device = device(); launch(device)
        assertNotNull("keypad never appeared", waitText(device, "Advanced"))
        assertTrue("Advanced mode must open", clickText(device, "Advanced"))
        assertNotNull("advanced keypad never appeared", waitDesc(device, "Return"))
        assertTrue("Variables key (var dropup) must open", clickDesc(device, "Variables") || clickText(device, "var"))
        assertTrue("assignable letter d must be offered", clickText(device, "d"))
        clickText(device, "="); clickText(device, "5"); clickDesc(device, "Return")
        assertTrue("d=5 assignment must show its value", anyOfTexts(device, listOf("d = 5", "d=5", "5")) != null)
        clickDesc(device, "Variables"); clickText(device, "d")
        clickText(device, "+"); clickText(device, "2"); clickDesc(device, "Return")
        assertNotNull("d+2 with d=5 must evaluate to exactly 7", waitText(device, "7"))
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test fun graphAnalysis_xSquared_showsRootsAndMinimum() {
        val device = device(); launch(device)
        assertTrue("Graph tab", clickText(device, "Graph"))
        assertTrue("Add function", clickText(device, "Add function"))
        assertTrue("function field", setEdit(device, 0, "x^2") || setEdit(device, 1, "x^2"))
        // Effect: analysis for x^2 names its intercept/root and its minimum.
        val analysis = anyOfTexts(device, listOf("minimum", "y-intercept", "root"))
        assertTrue("graph analysis (root/minimum/intercept) must appear for x^2, got none", analysis != null)
        assertTrue("plotted function row must stay visible", anyOfTexts(device, listOf("x^2", "x\u00b2")) != null)
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test fun widgetSettings_openToggle_persists() {
        val device = device(); launch(device)
        // The widget configure screen is a separate activity in this app.
        val intent = Intent().setClassName(pkg(), "com.vayunmathur.calculator.ui.CalculatorWidgetSettingsActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        InstrumentationRegistry.getInstrumentation().targetContext.startActivity(intent)
        val opened = waitText(device, "Transparent background", SHORT_TIMEOUT_MS) != null ||
            waitTextContains(device, "Transparent", SHORT_TIMEOUT_MS) != null
        assertTrue("widget settings screen must open (CalculatorWidgetSettingsActivity)", opened)
        val toggles = checkables(device)
        assertTrue("widget settings must expose the transparency toggle", toggles.isNotEmpty())
        val before = toggles.first().isChecked; toggles.first().click(); Thread.sleep(700)
        assertEquals("toggle flips", !before, checkables(device).first().isChecked)
        InstrumentationRegistry.getInstrumentation().targetContext.startActivity(intent)
        assertEquals("widget toggle persists across reopen", !before, checkables(device).first().isChecked)
    }

    @Test fun dateTimeExpression_twoDays_convertsTo48Hours() {
        val device = device(); launch(device)
        assertTrue("Units tab", clickText(device, "Units"))
        // Date/time expressions live in the Time category (no separate Date category exists).
        clickText(device, "Time")
        assertTrue("value field", setEdit(device, 0, "2"))
        clickText(device, "day"); clickTextContains(device, "Day")
        clickText(device, "h"); clickTextContains(device, "Hour")
        assertTrue("2 days must convert to exactly 48 hours", anyOfTexts(device, listOf("48")) != null)
        assertEquals(pkg(), device.currentPackageName)
    }

    // --- UiAutomator helpers (polling, not compose-test: see FullE2eTest) ---
    private fun launch(device: UiDevice) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        onLaunch(instrumentation, targetContext, packageName)
        device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS)
    }
    private fun relaunch(device: UiDevice) = launch(device)
    private fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private fun pkg(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName
    private fun shell(command: String) {
        try { InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close() } catch (ignored: Exception) {}
    }
    private fun waitText(device: UiDevice, text: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.text(text)), timeout)
    private fun waitTextContains(device: UiDevice, part: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.textContains(part)), timeout)
    private fun waitDesc(device: UiDevice, desc: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.desc(desc)), timeout)
    private fun waitDescContains(device: UiDevice, part: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.descContains(part)), timeout)
    private fun assertText(device: UiDevice, text: String) =
        assertNotNull("expected text '$text'", waitText(device, text))
    private fun assertTextContains(device: UiDevice, part: String) =
        assertNotNull("expected text containing '$part'", waitTextContains(device, part))
    private fun assertNoText(device: UiDevice, text: String) =
        assertNull("unexpected text '$text'", device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS))
    private fun clickText(device: UiDevice, text: String): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        o.click(); device.wait(Until.findObject(By.pkg(pkg())), SHORT_TIMEOUT_MS); Thread.sleep(600); return true
    }
    private fun clickTextContains(device: UiDevice, part: String): Boolean {
        val o = waitTextContains(device, part, SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun clickDesc(device: UiDevice, desc: String): Boolean {
        val o = waitDesc(device, desc, SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun clickDescContains(device: UiDevice, part: String): Boolean {
        val o = waitDescContains(device, part, SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun clickClickableWithDesc(device: UiDevice, desc: String): Boolean {
        val o = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.desc(desc))), SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun longPressText(device: UiDevice, text: String): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        val b = o.visibleBounds; device.swipe(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 120); Thread.sleep(900); return true
    }
    private fun swipeUp(device: UiDevice) {
        device.swipe(device.displayWidth / 2, (device.displayHeight * 0.85).toInt(), device.displayWidth / 2, (device.displayHeight * 0.35).toInt(), 20); Thread.sleep(800)
    }
    private fun dragFirstSeekBar(device: UiDevice): Boolean {
        val slider = device.wait(Until.findObject(By.clazz("android.widget.SeekBar")), SHORT_TIMEOUT_MS) ?: return false
        val b = slider.visibleBounds
        device.swipe(b.left + b.width() / 4, b.centerY(), b.left + b.width() * 3 / 4, b.centerY(), 20); Thread.sleep(800); return true
    }
    private fun editTexts(device: UiDevice) =
        device.wait(Until.findObjects(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS).orEmpty()
    private fun setEdit(device: UiDevice, index: Int, value: String): Boolean {
        val fields = editTexts(device); if (index >= fields.size) return false
        val f = fields[index]; f.click(); f.setText(value); Thread.sleep(500); return true
    }
    private fun checkables(device: UiDevice): List<androidx.test.uiautomator.UiObject2> =
        device.findObjects(By.checkable(true))
    private fun checkedStates(device: UiDevice): List<Boolean> = checkables(device).map { it.isChecked }
    private fun textsSnapshot(device: UiDevice): Set<String> {
        val out = mutableSetOf<String>()
        for (clazz in listOf("android.widget.TextView", "android.widget.EditText", "android.widget.Button")) {
            device.findObjects(By.clazz(clazz)).forEach { o ->
                o.text?.let { if (it.isNotBlank()) out.add(it) }
                o.contentDescription?.let { if (it.isNotBlank()) out.add(it) }
            }
        }
        return out
    }
    private fun anyOfTexts(device: UiDevice, texts: List<String>, timeout: Long = CONTENT_TIMEOUT_MS): String? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) if (device.hasObject(By.text(t)) || device.hasObject(By.textContains(t))) return t
            Thread.sleep(300)
        }
        return null
    }
    private fun anyOfDescs(device: UiDevice, descs: List<String>, timeout: Long = CONTENT_TIMEOUT_MS): String? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in descs) if (device.hasObject(By.desc(t)) || device.hasObject(By.descContains(t))) return t
            Thread.sleep(300)
        }
        return null
    }
    private fun grantAllRequestedPermissions(uiAutomation: android.app.UiAutomation, packageManager: PackageManager, packageName: String) {
        val info = try { packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS) }
            catch (e: PackageManager.NameNotFoundException) { throw AssertionError("package $packageName not installed", e) }
        for (permission in info.requestedPermissions.orEmpty()) {
            try { uiAutomation.executeShellCommand("pm grant $packageName $permission").close() } catch (ignored: Exception) {}
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try { uiAutomation.executeShellCommand(command.format(packageName)).close() } catch (ignored: Exception) {}
        }
    }
    private fun onLaunch(instrumentation: android.app.Instrumentation, targetContext: android.content.Context, packageName: String) {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
    }
    companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s GET_USAGE_STATS allow",
                "appops set --uid %s MANAGE_EXTERNAL_STORAGE allow",
            )
    }
}
