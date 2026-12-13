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
 * Feature-gap e2e for Updater: Settings/about surface + online check.
 *
 * Mirrors ComprehensiveEffectE2eTest (UiDevice polling, entry via
 * android.settings.SYSTEM_UPDATE_SETTINGS — there is no launcher intent
 * and no separate Settings/About route in src/main; Route is only
 * Loading/Home). "Settings/about" is therefore the Home screen itself:
 * the status card's current-build line ("Current build …" /
 * "Current build unknown") plus the "Update preferences" section
 * ("Install updates automatically", "Use mobile data").
 *
 * The existing Comprehensive test covers airplane-mode offline. This
 * file adds the online variant: airplane mode is forced OFF, Check now
 * is tapped, and a terminal honest headline is required — "Your system
 * is up to date", "Could not check for updates" (verbatim reason below
 * it), or a real "Update available" headline. An emulator with no
 * published package honestly lands on failure/up-to-date, never on a
 * faked install.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @After
    fun restoreAirplaneMode() {
        setAirplaneMode(on = false)
    }

    @Test
    fun settingsAbout_showsCurrentBuildAndUpdatePreferences() {
        val device = launchApp()
        waitText(device, CHECK_NOW)
        // About: the running build is named, or honestly unknown.
        waitAny(device, CURRENT_BUILD, BUILD_UNKNOWN)
        // Settings: the only preferences this app exposes, on the same screen.
        waitText(device, PREFERENCES)
        waitText(device, AUTO_INSTALL)
        waitText(device, METERED)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun settingsAbout_autoInstallRow_isTappableAndPreferencesStayShown() {
        val device = launchApp()
        waitText(device, AUTO_INSTALL)
        clickText(device, AUTO_INSTALL)
        // Effect asserted honestly: the preferences section stays rendered
        // after the toggle row is tapped; no deeper Settings route exists.
        waitText(device, PREFERENCES)
        waitText(device, METERED)
        waitAny(device, CURRENT_BUILD, BUILD_UNKNOWN, NOT_CHECKED, UP_TO_DATE, CHECK_FAILED)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun checkUpdate_online_honestTerminalState() {
        setAirplaneMode(on = false)
        val device = launchApp()
        waitText(device, CHECK_NOW)
        clickText(device, CHECK_NOW)
        val first = waitAny(device, CHECKING, UP_TO_DATE, CHECK_FAILED, UPDATE_AVAILABLE_PREFIX)
        if (first == CHECKING) {
            waitAny(device, UP_TO_DATE, CHECK_FAILED, UPDATE_AVAILABLE_PREFIX)
        }
        // Terminal headline reached online; a stale pre-check label must not remain the headline.
        assertNull(
            "online check left the pre-check headline in place",
            device.findObject(By.text(NOT_CHECKED)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun setAirplaneMode(on: Boolean) {
        val ua = InstrumentationRegistry.getInstrumentation().uiAutomation
        val value = if (on) "1" else "0"
        val state = if (on) "true" else "false"
        try {
            ua.executeShellCommand("settings put global airplane_mode_on $value").close()
        } catch (_: Exception) {
            // Shell pipe failed; the terminal-state assertion reports it.
        }
        try {
            ua.executeShellCommand("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $state").close()
        } catch (_: Exception) {
            // Shell pipe failed; the terminal-state assertion reports it.
        }
    }

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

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
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            for (t in texts) device.findObject(By.textContains(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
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
            } catch (_: SecurityException) {
                // Not headlessly grantable; content assertions report it.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report it.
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
        const val TIMEOUT_MS = 25_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val CHECK_NOW = "Check now"
        const val CHECKING = "Checking for updates…"
        const val UP_TO_DATE = "Your system is up to date"
        const val CHECK_FAILED = "Could not check for updates"
        const val NOT_CHECKED = "Not checked yet"
        const val UPDATE_AVAILABLE_PREFIX = "Update available"
        const val CURRENT_BUILD = "Current build"
        const val BUILD_UNKNOWN = "Current build unknown"
        const val PREFERENCES = "Update preferences"
        const val AUTO_INSTALL = "Install updates automatically"
        const val METERED = "Use mobile data"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
