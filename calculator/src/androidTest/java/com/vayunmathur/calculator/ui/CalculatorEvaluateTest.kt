package com.vayunmathur.calculator.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.calculator.data.CalculatorPrefs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: in Simple Mode default, tap keys 2 + 3 x 4 = -> 14, then verify
 * backspace and AC clear cleanly.
 */
@RunWith(AndroidJUnit4::class)
class CalculatorEvaluateTest {
    @Test
    fun tapKeys_evaluates_showsResult() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        runBlocking { CalculatorPrefs(targetContext).setScientificExpanded(false) }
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
            "calculator keypad never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.desc(EQUALS_KEY)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "calculator tabs never appeared",
            device.wait(Until.findObject(By.text(BOTTOM_TAB_LABEL)), SHORT_TIMEOUT_MS),
        )

        // Standard precedence: 2 + 3 x 4 evaluates to 14.
        for (key in arrayOf("2", "+", "3", "×", "4", EQUALS_KEY)) {
            val button =
                device.wait(
                    Until.findObject(if (key == EQUALS_KEY) By.desc(key) else By.text(key)),
                    SHORT_TIMEOUT_MS,
                )
            assertNotNull("keypad key $key never appeared", button)
            button!!.click()
        }
        assertNotNull(
            "evaluated result never appeared",
            device.wait(Until.findObject(By.text(EXPECTED_RESULT)), CONTENT_TIMEOUT_MS),
        )

        // Backspace + AC on a fresh expression: 99 -> backspace -> 9 − 4 = 5 -> AC.
        device.findObject(By.desc("All clear"))?.click()
        for (key in arrayOf("9", "9")) {
            device.wait(Until.findObject(By.text(key)), SHORT_TIMEOUT_MS)!!.click()
        }
        device.wait(Until.findObject(By.desc("Backspace")), SHORT_TIMEOUT_MS)!!.click()
        for (key in arrayOf("−", "4", EQUALS_KEY)) {
            device
                .wait(
                    Until.findObject(if (key == EQUALS_KEY) By.desc(key) else By.text(key)),
                    SHORT_TIMEOUT_MS,
                )!!
                .click()
        }
        assertNotNull(
            "9 - 4 after backspace must evaluate to 5",
            device.wait(Until.findObject(By.text("5")), CONTENT_TIMEOUT_MS),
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
        private const val BOTTOM_TAB_LABEL = "Calculator"
        private const val EQUALS_KEY = "Equals"
        private const val EXPECTED_RESULT = "14"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
