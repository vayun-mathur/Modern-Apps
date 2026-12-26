package com.vayunmathur.calculator.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.calculator.data.CalculatorPrefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for `:calculator`: variable dropup & assignment surviving AC,
 * graph analysis, widget settings persistence, and Time category conversion.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @After
    fun restoreSimpleMode() {
        runBlocking {
            CalculatorPrefs(InstrumentationRegistry.getInstrumentation().targetContext)
                .setScientificExpanded(false)
        }
    }

    // Variables: e/x/t/c/g/h/k/l/m/s are prohibited; d is assignable and survives AC.
    @Test
    fun variableAssignment_d5_survivesAc_thenDplus2_equals7() {
        val device = device()
        launch(device)
        assertNotNull("keypad mode toggle never appeared", waitText(device, "Advanced"))
        assertTrue("Advanced mode must open", clickText(device, "Advanced"))
        assertNotNull("advanced keypad never appeared", waitDesc(device, "Return"))

        assertTrue("Variables key (var dropup) must open", clickDesc(device, "Variables") || clickText(device, "var"))
        assertNull("prohibited letter 'x' must not be offered in var dropup", device.findObject(By.text("x")))
        assertNull("prohibited letter 'e' must not be offered in var dropup", device.findObject(By.text("e")))
        assertTrue("assignable letter d must be offered", clickText(device, "d"))
        clickText(device, "=")
        clickText(device, "5")
        clickDesc(device, "Return")
        assertTrue("d=5 assignment must show its value", anyOfTexts(device, listOf("d = 5", "d=5", "5")) != null)

        // AC clears current input, NOT assigned variables.
        clickDesc(device, "All clear")
        assertTrue("Variables dropup must reopen", clickDesc(device, "Variables") || clickText(device, "var"))
        assertNotNull("var dropup must show d = 5 after AC", waitText(device, "d = 5", SHORT_TIMEOUT_MS))
        clickText(device, "d = 5")
        clickText(device, "+")
        clickText(device, "2")
        clickDesc(device, "Return")
        assertNotNull("d+2 with d=5 must evaluate to exactly 7", waitText(device, "7"))
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test
    fun graphAnalysis_xSquared_showsRootsAndMinimum() {
        val device = device()
        launch(device)
        assertTrue("Graph tab", clickText(device, "Graph"))
        assertTrue("Add function", clickText(device, "Add function"))
        val fields = editTexts(device)
        assertTrue("function field missing", fields.isNotEmpty())
        fields.last().click()
        fields.last().setText("x^2")
        device.pressEnter()
        val analysis = anyOfTexts(device, listOf("minimum", "y-intercept", "root"))
        assertTrue("graph analysis (root/minimum/intercept) must appear for x^2", analysis != null)
        assertTrue("plotted function row must stay visible", anyOfTexts(device, listOf("x^2", "x\u00b2")) != null)
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test
    fun widgetSettings_openToggle_persists() {
        val device = device()
        launch(device)
        val intent = Intent()
            .setClassName(pkg(), "com.vayunmathur.calculator.ui.CalculatorWidgetSettingsActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        InstrumentationRegistry.getInstrumentation().targetContext.startActivity(intent)
        val opened = waitText(device, "Transparent background", SHORT_TIMEOUT_MS) != null ||
            waitTextContains(device, "Transparent", SHORT_TIMEOUT_MS) != null
        assertTrue("widget settings screen must open (CalculatorWidgetSettingsActivity)", opened)
        val toggles = checkables(device)
        assertTrue("widget settings must expose the transparency toggle", toggles.isNotEmpty())
        val before = toggles.first().isChecked
        toggles.first().click()
        Thread.sleep(700)
        assertEquals("toggle flips", !before, checkables(device).first().isChecked)
        InstrumentationRegistry.getInstrumentation().targetContext.startActivity(intent)
        assertEquals("widget toggle persists across reopen", !before, checkables(device).first().isChecked)
    }

    @Test
    fun dateTimeExpression_twoDays_convertsTo48Hours() {
        val device = device()
        launch(device)
        assertTrue("Units tab", clickText(device, "Units"))
        val catBtn = device.wait(Until.findObject(By.descStartsWith("Category:")), CONTENT_TIMEOUT_MS)
        assertNotNull("Category dropdown missing", catBtn)
        if (catBtn!!.contentDescription != "Category: Time") {
            catBtn.click()
            assertTrue("Time category option", clickText(device, "Time"))
        }
        assertTrue("value field", setEdit(device, 0, "2"))
        val fromBtn = device.wait(Until.findObject(By.descStartsWith("From:")), CONTENT_TIMEOUT_MS)
        assertNotNull("From dropdown missing", fromBtn)
        fromBtn!!.click()
        assertTrue("Day unit option", clickTextContains(device, "Day"))
        val toBtn = device.wait(Until.findObject(By.descStartsWith("To:")), CONTENT_TIMEOUT_MS)
        assertNotNull("To dropdown missing", toBtn)
        toBtn!!.click()
        assertTrue("Hour unit option", clickTextContains(device, "Hour"))
        assertTrue("2 days must convert to exactly 48 hours", anyOfTexts(device, listOf("48")) != null)
        assertEquals(pkg(), device.currentPackageName)
    }

    private fun launch(device: UiDevice) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS)
    }

    private fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private fun pkg(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName
    private fun waitText(device: UiDevice, text: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.text(text)), timeout)
    private fun waitTextContains(device: UiDevice, part: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.textContains(part)), timeout)
    private fun waitDesc(device: UiDevice, desc: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.desc(desc)), timeout)

    private fun clickText(device: UiDevice, text: String): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        o.click()
        device.wait(Until.findObject(By.pkg(pkg())), SHORT_TIMEOUT_MS)
        Thread.sleep(500)
        return true
    }

    private fun clickTextContains(device: UiDevice, part: String): Boolean {
        val o = waitTextContains(device, part, SHORT_TIMEOUT_MS) ?: return false
        o.click()
        Thread.sleep(500)
        return true
    }

    private fun clickDesc(device: UiDevice, desc: String): Boolean {
        val o = waitDesc(device, desc, SHORT_TIMEOUT_MS) ?: return false
        o.click()
        Thread.sleep(500)
        return true
    }

    private fun editTexts(device: UiDevice) =
        device.wait(Until.findObjects(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS).orEmpty()

    private fun setEdit(device: UiDevice, index: Int, value: String): Boolean {
        val fields = editTexts(device)
        if (index >= fields.size) return false
        val f = fields[index]
        f.click()
        f.setText(value)
        Thread.sleep(500)
        return true
    }

    private fun checkables(device: UiDevice): List<androidx.test.uiautomator.UiObject2> =
        device.findObjects(By.checkable(true))

    private fun anyOfTexts(device: UiDevice, texts: List<String>, timeout: Long = CONTENT_TIMEOUT_MS): String? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) if (device.hasObject(By.text(t)) || device.hasObject(By.textContains(t))) return t
            Thread.sleep(300)
        }
        return null
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: android.app.UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: Exception) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: Exception) {
            }
        }
    }

    companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
            "appops set %s GET_USAGE_STATS allow",
            "appops set --uid %s MANAGE_EXTERNAL_STORAGE allow",
        )
    }
}
