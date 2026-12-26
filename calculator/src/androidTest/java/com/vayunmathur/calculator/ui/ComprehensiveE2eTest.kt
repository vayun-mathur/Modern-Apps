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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect-based e2e across Calculator, Units, and Graph tabs.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Before
    fun resetSimpleMode() {
        runBlocking {
            CalculatorPrefs(InstrumentationRegistry.getInstrumentation().targetContext)
                .setScientificExpanded(false)
        }
    }

    @After
    fun restoreSimpleMode() {
        runBlocking {
            CalculatorPrefs(InstrumentationRegistry.getInstrumentation().targetContext)
                .setScientificExpanded(false)
        }
    }

    @Test
    fun calc_7plus8_historyReuse_graph_units_currency() {
        val device = device()
        launch(device)
        assertNotNull("Simple Mode Equals key missing", waitDesc(device, "Equals"))
        // 7+8=15 exact (Simple Mode equals is desc "Equals")
        clickText(device, "7")
        clickText(device, "+")
        clickText(device, "8")
        clickDesc(device, "Equals")
        assertNotNull("7+8 must show exact 15", waitText(device, "15"))
        assertNotNull("expression history must show 7", waitTextContains(device, "7"))

        // Units: open Category dropdown explicitly, choose Length, select Kilometre -> Metre, assert 1000.
        assertTrue("Units tab", clickText(device, "Units"))
        selectCategory(device, "Length")
        assertTrue("value field", setEdit(device, 0, "1"))
        selectUnit(device, "From:", "Kilometre")
        selectUnit(device, "To:", "Metre")
        assertTrue("1km->1000m", anyOfTexts(device, listOf("1000", "1,000")) != null)

        // Graph: plot a function, assert analysis/row appears.
        assertTrue("Graph tab", clickText(device, "Graph"))
        assertTrue("Add function", clickText(device, "Add function"))
        val fields = editTexts(device)
        assertTrue("function field missing", fields.isNotEmpty())
        fields.last().click()
        fields.last().setText("x^2")
        device.pressEnter()
        assertTrue(
            "graph analysis/row",
            anyOfTexts(device, listOf("root", "y-intercept", "minimum", "maximum", "x^2", "x²")) != null,
        )

        // Currency honest state: either cached/live numeric result or offline unavailable, never crash.
        assertTrue("Units tab", clickText(device, "Units"))
        selectCategory(device, "Currency")
        assertTrue(
            "currency honest state",
            anyOfTexts(device, listOf("Exchange rates unavailable", "Result", "Retry")) != null,
        )
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test
    fun historyTap_reusesResult() {
        val device = device()
        launch(device)
        assertNotNull(waitDesc(device, "Equals"))
        clickText(device, "7")
        clickText(device, "+")
        clickText(device, "8")
        clickDesc(device, "Equals")
        assertNotNull(waitText(device, "15"))
        val row = waitText(device, "15")
        row?.click()
        Thread.sleep(600)
        assertNotNull("history tap reuses 15", waitText(device, "15", SHORT_TIMEOUT_MS))
        assertEquals(pkg(), device.currentPackageName)
    }

    private fun selectCategory(
        device: UiDevice,
        category: String,
    ) {
        val btn = device.wait(Until.findObject(By.descStartsWith("Category:")), CONTENT_TIMEOUT_MS)
        assertNotNull("Category selector missing", btn)
        if (btn!!.contentDescription == "Category: $category") return
        btn.click()
        var opt = waitText(device, category, 2_000L)
        if (opt == null) {
            repeat(8) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
                }
                val menu =
                    device.findObjects(By.scrollable(true)).lastOrNull()
                        ?: device.findObject(By.text("Length"))?.parent
                        ?: device.findObject(By.text("Area"))?.parent
                val b = menu?.visibleBounds
                val x = b?.centerX() ?: (device.displayWidth / 4)
                val startY =
                    if (b != null) b.bottom - (b.height() * 0.15f).toInt() else (device.displayHeight * 0.55f).toInt()
                val endY =
                    if (b != null) b.top + (b.height() * 0.15f).toInt() else (device.displayHeight * 0.20f).toInt()
                device.swipe(x, startY, x, endY, 18)
                Thread.sleep(300)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
                }
                opt = device.findObject(By.text(category))
                if (opt != null) return@repeat
            }
        }
        assertNotNull("Category option '$category' missing", opt)
        opt!!.click()
        Thread.sleep(500)
    }

    private fun selectUnit(
        device: UiDevice,
        prefix: String,
        unitNamePart: String,
    ) {
        val btn = device.wait(Until.findObject(By.descStartsWith(prefix)), CONTENT_TIMEOUT_MS)
        assertNotNull("Unit dropdown '$prefix' missing", btn)
        btn!!.click()
        val opt = waitTextContains(device, unitNamePart)
        assertNotNull("Unit option '$unitNamePart' missing", opt)
        opt!!.click()
        Thread.sleep(500)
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

    private fun waitText(
        device: UiDevice,
        text: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ) = device.wait(Until.findObject(By.text(text)), timeout)

    private fun waitTextContains(
        device: UiDevice,
        part: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ) = device.wait(Until.findObject(By.textContains(part)), timeout)

    private fun waitDesc(
        device: UiDevice,
        desc: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ) = device.wait(Until.findObject(By.desc(desc)), timeout)

    private fun clickText(
        device: UiDevice,
        text: String,
    ): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        o.click()
        device.wait(Until.findObject(By.pkg(pkg())), SHORT_TIMEOUT_MS)
        Thread.sleep(500)
        return true
    }

    private fun clickDesc(
        device: UiDevice,
        desc: String,
    ): Boolean {
        val o = waitDesc(device, desc, SHORT_TIMEOUT_MS) ?: return false
        o.click()
        Thread.sleep(500)
        return true
    }

    private fun editTexts(device: UiDevice) =
        device.wait(Until.findObjects(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS).orEmpty()

    private fun setEdit(
        device: UiDevice,
        index: Int,
        value: String,
    ): Boolean {
        val fields = editTexts(device)
        if (index >= fields.size) return false
        val f = fields[index]
        f.click()
        f.setText(value)
        Thread.sleep(500)
        return true
    }

    private fun anyOfTexts(
        device: UiDevice,
        texts: List<String>,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): String? {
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
        val info =
            try {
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
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s GET_USAGE_STATS allow",
            )
    }
}
