package com.vayunmathur.calculator.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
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
 * Journey: Graph tab — add function, plot x^2-4, toggle curve visibility and
 * polar/Cartesian mode, collapse/expand function list, and remove function.
 */
@RunWith(AndroidJUnit4::class)
class CalculatorGraphTest {
    @Test
    fun graphTab_addPlotToggleAndRemoveFunction() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "calculator never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(GRAPH_TAB)), CONTENT_TIMEOUT_MS),
        )

        device.findObject(By.text(GRAPH_TAB))!!.click()
        val add = device.wait(Until.findObject(By.text(ADD_FUNCTION)), CONTENT_TIMEOUT_MS)
        assertNotNull("graph screen never opened", add)
        add!!.click()
        assertNotNull(
            "function editor never appeared",
            device.wait(Until.findObject(By.text(FUNCTION_PLACEHOLDER)), CONTENT_TIMEOUT_MS),
        )

        // Plot x^2-4 into the newly added function field.
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("function input field missing", fields)
        val targetField = fields!!.last()
        targetField.click()
        targetField.setText("x^2-4")
        device.pressEnter()
        device.waitForIdle()

        // Toggle curve visibility swatch.
        val visToggle = device.wait(Until.findObject(By.desc("Show or hide this curve")), SHORT_TIMEOUT_MS)
        assertNotNull("curve visibility toggle missing", visToggle)
        visToggle!!.click()
        device.waitForIdle()
        visToggle.click()
        device.waitForIdle()

        // Toggle Cartesian y= -> Polar r= -> back to y=.
        val cartesianBtn = device.wait(Until.findObject(By.text("y=")), SHORT_TIMEOUT_MS)
        assertNotNull("Cartesian y= toggle missing", cartesianBtn)
        cartesianBtn!!.click()
        assertNotNull(
            "Polar r= toggle should appear",
            device.wait(Until.findObject(By.text("r=")), SHORT_TIMEOUT_MS),
        )
        device.findObject(By.text("r="))?.click()
        assertNotNull(
            "Cartesian y= should return",
            device.wait(Until.findObject(By.text("y=")), SHORT_TIMEOUT_MS),
        )

        // Collapse and re-expand the function list.
        val collapse = waitFor(device, By.desc("Collapse function list"), SHORT_TIMEOUT_MS)
        assertNotNull("collapse button missing", collapse)
        collapse!!.click()
        val expand = waitFor(device, By.desc("Expand function list"), SHORT_TIMEOUT_MS)
        assertNotNull("expand button never appeared after collapse", expand)
        expand!!.click()

        // Remove all function rows via "Remove function" and verify the list clears.
        val removeButtons = waitForAll(device, By.desc("Remove function"), SHORT_TIMEOUT_MS)
        assertTrue("expected at least one Remove function button", removeButtons.isNotEmpty())
        repeat(removeButtons.size) {
            waitFor(device, By.desc("Remove function"), SHORT_TIMEOUT_MS)?.click()
            device.waitForIdle()
            clearAccessibilityCache()
        }
        assertTrue(
            "plotted function should be cleared after removing all rows",
            waitGone(device, By.text("x^2-4"), SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    private fun waitFor(
        device: UiDevice,
        selector: androidx.test.uiautomator.BySelector,
        timeoutMs: Long,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    private fun waitForAll(
        device: UiDevice,
        selector: androidx.test.uiautomator.BySelector,
        timeoutMs: Long,
    ): List<UiObject2> {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val found = device.findObjects(selector)
            if (found.isNotEmpty()) return found
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObjects(selector)
    }

    private fun waitGone(
        device: UiDevice,
        selector: androidx.test.uiautomator.BySelector,
        timeoutMs: Long,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (!device.hasObject(selector)) return true
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return !device.hasObject(selector)
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        val commands =
            info.requestedPermissions.orEmpty().map { "pm grant $packageName $it" } +
                SPECIAL_ACCESS_COMMANDS.map { it.format(packageName) }
        for (command in commands) {
            try {
                uiAutomation.executeShellCommand(command).close()
            } catch (ignored: Exception) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GRAPH_TAB = "Graph"
        private const val ADD_FUNCTION = "Add function"
        private const val FUNCTION_PLACEHOLDER = "f(x)"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
