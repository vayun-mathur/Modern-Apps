package com.vayunmathur.setupwizard.ui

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Core-journey e2e: drives the app's primary user flow with real
 * navigation/interaction assertions, beyond the launch-only FullE2eTest.
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 * Core flow: welcome step -> Next -> the next setup step (Wi-Fi for the primary user).
 * Completing setup would provision the device, so the journey stops one step in.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Test
    fun welcomeToNextStep_coreJourney() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        // Entry as in FullE2eTest: SETUP_WIZARD intent + setup marked incomplete.
        runShellIgnoringFailures(
            instrumentation.uiAutomation,
            "settings put secure user_setup_complete 0",
        )
        val entry =
            Intent(Intent.ACTION_MAIN)
                .addCategory("android.intent.category.SETUP_WIZARD")
                .addCategory(Intent.CATEGORY_DEFAULT)
                .setPackage(packageName)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(entry)
        assertGateAbsent(device)
        waitText(device, "Welcome to Modern Apps OS")
        clickText(device, "Next")
        waitAny(
            device,
            "Connect to Wi-Fi",
            "Location services",
            "Set up your device in a few steps.",
        )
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
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
    }

    fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 =
        requireNotNull(device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)) {
            "never appeared: $text"
        }

    fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val o = waitText(device, text)
        // Text itself may not be the clickable node; click its centre hits the parent.
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun clickTextIfPresent(
        device: UiDevice,
        text: String,
    ): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), OPTIONAL_CLICK_MS) ?: return false
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
        return true
    }

    fun fillField(
        device: UiDevice,
        index: Int,
        value: String,
    ) {
        val fields =
            requireNotNull(
                device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS),
            ) { "no edit fields" }
        assertTrue("missing field $index", fields.size > index)
        fields[index].click()
        fields[index].setText(value)
    }

    fun grantAll(
        ua: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            runShellIgnoringFailures(ua, "pm grant $pkg $p")
        }
        for (c in SPECIAL) {
            runShellIgnoringFailures(ua, c.format(pkg))
        }
    }

    private fun runShellIgnoringFailures(
        ua: UiAutomation,
        command: String,
    ) {
        try {
            ua.executeShellCommand(command).close()
        } catch (_: SecurityException) {
            // Permission or appop is not headlessly grantable on this build.
        } catch (_: IOException) {
            // Shell pipe failed; the UI assertions below report any real block.
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val OPTIONAL_CLICK_MS = 3_000L
        const val POLL_INTERVAL_MS = 250L
        const val CLICK_SETTLE_MS = 600L
        const val GATE = "Grant Required Permissions"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
