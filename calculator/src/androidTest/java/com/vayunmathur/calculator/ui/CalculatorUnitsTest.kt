package com.vayunmathur.calculator.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: Units tab — switch categories through the Category dropdown, verify
 * conversion result and unit swap.
 */
@RunWith(AndroidJUnit4::class)
class CalculatorUnitsTest {
    @Test
    fun unitsTab_selectCategoryAndSwap_showsResult() {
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
        val unitsTab = device.wait(Until.findObject(By.text(UNITS_TAB)), CONTENT_TIMEOUT_MS)
        assertNotNull("Units tab never appeared", unitsTab)
        unitsTab!!.click()

        // Open Category dropdown via its stable "Category: <name>" content description.
        val categoryBtn = device.wait(Until.findObject(By.descStartsWith("Category:")), CONTENT_TIMEOUT_MS)
        assertNotNull("category selector never appeared", categoryBtn)
        val currentDesc = categoryBtn!!.contentDescription.orEmpty()
        val target = if (currentDesc.endsWith("Mass")) "Length" else "Mass"
        categoryBtn.click()
        val option = device.wait(Until.findObject(By.text(target)), CONTENT_TIMEOUT_MS)
        assertNotNull("$target category never appeared", option)
        option!!.click()
        assertNotNull(
            "$target category was not selected",
            device.wait(Until.findObject(By.desc("Category: $target")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "converter result never appeared",
            device.wait(Until.findObject(By.text(RESULT_LABEL)), CONTENT_TIMEOUT_MS),
        )

        // Swap units flips From and To descriptions.
        val fromBefore = device.wait(Until.findObject(By.descStartsWith("From:")), SHORT_TIMEOUT_MS)?.contentDescription
        val swap = device.wait(Until.findObject(By.desc("Swap units")), SHORT_TIMEOUT_MS)
        assertNotNull("Swap units button never appeared", swap)
        swap!!.click()
        device.waitForIdle()
        val fromAfter = device.wait(Until.findObject(By.descStartsWith("From:")), SHORT_TIMEOUT_MS)?.contentDescription
        assertTrue(
            "Swap units should change From unit (before=$fromBefore, after=$fromAfter)",
            fromBefore != null && fromAfter != null && fromBefore != fromAfter,
        )
        assertEquals(packageName, device.currentPackageName)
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
        private const val UNITS_TAB = "Units"
        private const val RESULT_LABEL = "Result"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
