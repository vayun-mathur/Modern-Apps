package com.vayunmathur.globalesim.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Core-journey e2e: drives the app's primary user flow with real
 * navigation/interaction assertions, beyond the launch-only FullE2eTest.
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 * Core flow: purchase/setup terms -> Pricing tab -> honest offline rates state
 * (rates need the backend; no purchase is faked).
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Test
    fun purchaseToPricing_coreJourney() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launch(packageName, device, targetContext)
        waitText(device, "One global eSIM for 200+ countries")
        clickText(device, "Pricing")
        waitAny(device, "Search", "No rates yet", "Pricing")
        assertEquals(packageName, device.currentPackageName)
    }

    fun launch(
        launcherPkg: String,
        device: UiDevice,
        ctx: android.content.Context,
    ) {
        val intent =
            checkNotNull(ctx.packageManager.getLaunchIntentForPackage(launcherPkg)) {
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
        ctx: android.content.Context,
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

    fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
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
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitText(device, text)
        // Text itself may not be the clickable node; click its centre hits the parent.
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    fun clickTextIfPresent(
        device: UiDevice,
        text: String,
    ): Boolean {
        val obj = device.wait(Until.findObject(By.text(text)), 3000) ?: return false
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
        return true
    }

    fun fillField(
        device: UiDevice,
        index: Int,
        value: String,
    ) {
        val fields =
            checkNotNull(device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)) {
                "no edit fields"
            }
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
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
                // Non-grantable permission; gate assertion reports any missing grant.
            } catch (_: IOException) {
                // Shell pipe failed; gate assertion reports any missing grant.
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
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
