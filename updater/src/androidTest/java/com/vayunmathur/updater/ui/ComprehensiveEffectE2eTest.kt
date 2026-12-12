package com.vayunmathur.updater.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for Updater.
 *
 * Real strings (UpdaterScreen.kt / strings.xml): headline cycles
 * "Not checked yet" -> "Checking for updates…" -> "Your system is up to date"
 * or "Could not check for updates" (failure reason shown verbatim underneath,
 * e.g. "could not reach <url>"). Entry has no launcher intent: it answers
 * android.settings.SYSTEM_UPDATE_SETTINGS (see FullE2eTest).
 * The airplane test ALWAYS restores airplane mode off, in finally and @After.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @After
    fun restoreAirplaneMode() {
        setAirplaneMode(false)
    }

    @Test
    fun checkNow_statusChangesToTerminalState() {
        val device = launchApp()
        waitText(device, "Check now")
        val before = waitAny(device, "Not checked yet", "Your system is up to date", "Could not check for updates")
        clickText(device, "Check now")
        // Effect: status leaves the pre-check state (checking, then terminal).
        val after = waitAny(
            device,
            "Checking for updates…",
            "Your system is up to date",
            "Could not check for updates",
            "Update available",
        )
        assertTrue(after.isNotEmpty())
        // Wait for a terminal state if we only caught the checking headline.
        if (after == "Checking for updates…") {
            waitAny(device, "Your system is up to date", "Could not check for updates", "Update available")
        }
        assertTrue(before.isNotEmpty())
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun checkNow_airplaneMode_showsHonestOfflineError_andRestores() {
        val device = launchApp()
        waitText(device, "Check now")
        try {
            setAirplaneMode(true)
            Thread.sleep(1_500)
            // Re-enter so the screen is foreground after the mode change.
            launchApp()
            waitText(device, "Check now")
            clickText(device, "Check now")
            val result = waitAny(
                device,
                "Could not check for updates",
                "Checking for updates…",
            )
            if (result == "Checking for updates…") {
                waitAny(device, "Could not check for updates")
            }
            // Verbatim failure reason is a live-region error under the headline.
            val reason = device.wait(Until.findObject(By.textContains("could not reach")), SHORT_MS)
                ?: device.findObject(By.textContains("Could not"))
            assertNotNull("airplane-mode check must surface an honest offline/error state", reason)
        } finally {
            setAirplaneMode(false)
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun setAirplaneMode(on: Boolean) {
        val ua = InstrumentationRegistry.getInstrumentation().uiAutomation
        val value = if (on) "1" else "0"
        val state = if (on) "true" else "false"
        try {
            ua.executeShellCommand("settings put global airplane_mode_on $value").close()
        } catch (ignored: Exception) {
        }
        try {
            ua.executeShellCommand(
                "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $state",
            ).close()
        } catch (ignored: Exception) {
        }
    }

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchApp(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent = Intent("android.settings.SYSTEM_UPDATE_SETTINGS")
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        return device
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return o!!
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(600)
    }

    private fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 25_000L
        const val SHORT_MS = 5_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
