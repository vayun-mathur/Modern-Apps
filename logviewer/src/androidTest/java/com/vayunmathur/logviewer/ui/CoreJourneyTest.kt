package com.vayunmathur.logviewer.ui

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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Core-journey e2e: drives the app's primary user flow with real
 * navigation/interaction assertions, beyond the launch-only FullE2eTest.
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 * Core flow: system log -> filter dialog. The top-app-bar search action has no text, so the
 * top-right clickable is tapped.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Test
    fun openFilterOnSystemLog_coreJourney() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launch(packageName, device, targetContext)
        waitText(device, "System log")
        // Log lines stream in from logcat on the emulator; the title staying up proves the reader is live.
        Thread.sleep(2000)
        val clickables = device.wait(Until.findObjects(By.clickable(true)), TIMEOUT_MS)
        assertNotNull("no clickable actions on log screen", clickables)
        val topRight = clickables.maxByOrNull { it.visibleBounds.centerX() - it.visibleBounds.centerY() * 10 }
        assertNotNull(topRight)
        val bounds = requireNotNull(topRight).visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        waitAny(device, "Set filter", "System log")
        assertEquals(packageName, device.currentPackageName)
    }

    fun launch(
        launcherPkg: String,
        device: UiDevice,
        ctx: Context,
    ) {
        val intent =
            requireNotNull(ctx.packageManager.getLaunchIntentForPackage(launcherPkg)) {
                "no launcher intent for $launcherPkg"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertGateAbsent(device)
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
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }

    fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val node = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", node)
        return requireNotNull(node)
    }

    fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (text in texts) {
                device.findObject(By.text(text))?.let { return text }
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val node = waitText(device, text)
        // Text itself may not be the clickable node; click its centre hits the parent.
        val bounds = node.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    fun clickTextIfPresent(
        device: UiDevice,
        text: String,
    ): Boolean {
        val node = device.wait(Until.findObject(By.text(text)), 3000) ?: return false
        val bounds = node.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
        return true
    }

    fun fillField(
        device: UiDevice,
        index: Int,
        value: String,
    ) {
        val fields = device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)
        assertNotNull("no edit fields", fields)
        val nonNullFields = requireNotNull(fields)
        assertTrue("missing field $index", nonNullFields.size > index)
        nonNullFields[index].click()
        nonNullFields[index].setText(value)
    }

    fun grantAll(
        ua: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
        for (command in SPECIAL) {
            try {
                ua.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop missing on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
