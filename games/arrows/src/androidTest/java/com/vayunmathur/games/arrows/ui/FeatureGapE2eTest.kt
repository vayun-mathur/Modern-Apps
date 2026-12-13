package com.vayunmathur.games.arrows.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e: the Daily mode and the Settings toggle, which the sibling
 * tests never leave the Levels board to visit.
 *
 * The mode chooser sits in the top bar: its button shows the current mode
 * ("Level N" for the ladder), and its menu lists "Levels" / "Daily" plainly.
 * The board is canvas-drawn; arrows do carry TalkBack descriptions ("Arrow
 * pointing …", as GamePlayTest uses), so a daily board is asserted through
 * that description plus the Daily title — never through arrow positions. The
 * Settings toggle's checked state is not exposed as text, so the settings
 * test honestly asserts the row is present and tappable and the app stays in
 * front, as its name says.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun dailyMode_openDailyBoard_showsDailyTitleAndArrows() {
        val (device, packageName) = launchApp()

        assertNotNull(
            "arrows board never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.textStartsWith(LEVEL_TITLE_PREFIX)), CONTENT_TIMEOUT_MS),
        )

        // Open the mode chooser from its top-bar button ("Level N" title).
        val chooser = device.wait(Until.findObject(By.textStartsWith(LEVEL_TITLE_PREFIX)), CONTENT_TIMEOUT_MS)
        assertNotNull("mode chooser never appeared on the arrows board", chooser)
        chooser!!.click()

        val dailyOption = device.wait(Until.findObject(By.text(MODE_DAILY_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("daily mode option never appeared in the mode menu", dailyOption)
        dailyOption!!.click()

        // Daily board: the title now reads Daily and arrows are on the board.
        assertNotNull(
            "daily title never appeared after switching to Daily",
            device.wait(Until.findObject(By.text(MODE_DAILY_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "no arrow appeared on the daily board",
            device.wait(Until.findObject(By.descContains(ARROW_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_showBlockedRoutesToggle_isPresentAndTappable_checkedStateNotObservable() {
        val (device, packageName) = launchApp()

        assertNotNull(
            "arrows board never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.textStartsWith(LEVEL_TITLE_PREFIX)), CONTENT_TIMEOUT_MS),
        )

        val settingsButton = device.wait(Until.findObject(By.desc(SETTINGS_BUTTON_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("settings button never appeared on the arrows board", settingsButton)
        settingsButton!!.click()

        assertNotNull(
            "settings screen never appeared",
            device.wait(Until.findObject(By.text(SETTINGS_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val toggleRow = device.wait(Until.findObject(By.text(SHOW_ROUTES_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("show blocked routes toggle never appeared in settings", toggleRow)

        // Flip it. Its checked state is not text-observable, so the honest
        // assertion is that the row survives the tap and the app stays in front.
        toggleRow!!.click()
        assertNotNull(
            "show blocked routes toggle vanished after tapping it",
            device.wait(Until.findObject(By.text(SHOW_ROUTES_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launchApp(): Pair<UiDevice, String> {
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
        return device to packageName
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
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
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the permission stays ungranted and the
                // content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val MODE_DAILY_LABEL = "Daily"
        private const val LEVEL_TITLE_PREFIX = "Level"
        private const val ARROW_DESC = "Arrow pointing"
        private const val SETTINGS_BUTTON_DESC = "Settings"
        private const val SETTINGS_TITLE = "Settings"
        private const val SHOW_ROUTES_LABEL = "Show blocked routes"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        /**
         * Special access behind some apps' gates: exact alarms + full-screen intent
         * have no pm-grantable permission, but the shell can flip their appops.
         * Ignored where the appop does not exist; the gate assertion reports it.
         */
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
