package com.vayunmathur.games.nonogram.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Feature-gap e2e: Settings and the Daily mode, which the sibling tests never
 * leave the Levels board's Fill/Cross toggle to visit.
 *
 * Nonogram's settings screen carries only the shared daily-reminder section,
 * so its honest observable is that section's "Daily puzzle reminder" row.
 * The reminder toggle's checked state is not exposed as text, so the settings
 * test asserts the row is present and tappable and the app stays in front, as
 * its name says. The board is canvas-drawn with per-cell descriptions, but a
 * daily puzzle's solution is date-seeded and unobservable here, so the daily
 * test asserts only the Daily title and the Fill mode chrome.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        NonogramE2eHarness.finishAllActivities(instrumentation)
        NonogramE2eHarness.resetAppState(instrumentation.targetContext)
    }

    @After
    fun tearDown() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        NonogramE2eHarness.finishAllActivities(instrumentation)
        NonogramE2eHarness.resetAppState(instrumentation.targetContext)
    }

    @Test
    fun dailyReminderDialog_toggle_isPresentAndTappable_checkedStateNotObservable() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val (device, packageName) = launchApp()

        assertNotNull(
            "nonogram board never appeared; the app may have crashed on launch",
            NonogramE2eHarness.waitForObject(instrumentation, device, By.text(MARK_MODE_FILL), CONTENT_TIMEOUT_MS),
        )

        val reminderButton =
            NonogramE2eHarness.waitForObject(
                instrumentation,
                device,
                By.pkg(packageName).desc(REMINDER_TITLE),
                CONTENT_TIMEOUT_MS,
            )
        assertNotNull("reminder button never appeared on the nonogram board", reminderButton)
        reminderButton!!.click()

        assertNotNull(
            "reminder dialog never appeared",
            NonogramE2eHarness.waitForObject(instrumentation, device, By.text(REMINDER_TITLE), CONTENT_TIMEOUT_MS),
        )
        val toggleRow =
            NonogramE2eHarness.waitForObject(instrumentation, device, By.text(DAILY_REMINDER_LABEL), CONTENT_TIMEOUT_MS)
        assertNotNull("daily reminder toggle never appeared in dialog", toggleRow)

        // Flip it. Its checked state is not text-observable, so the honest
        // assertion is that the row survives the tap and the app stays in front.
        toggleRow!!.click()
        assertNotNull(
            "daily reminder toggle vanished after tapping it",
            NonogramE2eHarness.waitForObject(
                instrumentation,
                device,
                By.text(DAILY_REMINDER_LABEL),
                CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun dailyMode_openDailyBoard_showsDailyTitleAndFillChrome_solutionNotObservable() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val (device, packageName) = launchApp()

        assertNotNull(
            "nonogram board never appeared; the app may have crashed on launch",
            NonogramE2eHarness.waitForObject(instrumentation, device, By.text(MARK_MODE_FILL), CONTENT_TIMEOUT_MS),
        )

        // Open the mode chooser from its top-bar button ("Level N" title).
        val chooser =
            NonogramE2eHarness.waitForObject(
                instrumentation,
                device,
                By.textStartsWith(LEVEL_TITLE_PREFIX),
                CONTENT_TIMEOUT_MS,
            )
        assertNotNull("mode chooser never appeared on the nonogram board", chooser)
        chooser!!.click()

        val dailyOption =
            NonogramE2eHarness.waitForObject(instrumentation, device, By.text(MODE_DAILY_LABEL), CONTENT_TIMEOUT_MS)
        assertNotNull("daily mode option never appeared in the mode menu", dailyOption)
        dailyOption!!.click()

        assertNotNull(
            "daily title never appeared after switching to Daily",
            NonogramE2eHarness.waitForObject(instrumentation, device, By.text(MODE_DAILY_LABEL), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "fill mode toggle never appeared on the daily board",
            NonogramE2eHarness.waitForObject(instrumentation, device, By.text(MARK_MODE_FILL), CONTENT_TIMEOUT_MS),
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
        val info =
            try {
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
        private const val MARK_MODE_FILL = "Fill"
        private const val MODE_DAILY_LABEL = "Daily"
        private const val LEVEL_TITLE_PREFIX = "Level"
        private const val REMINDER_TITLE = "Daily reminder"
        private const val DAILY_REMINDER_LABEL = "Daily puzzle reminder"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        /**
         * Special access behind some apps' gates: exact alarms + full-screen intent
         * have no pm-grantable permission, but the shell can flip their appops.
         * Ignored where the appop does not exist; the gate assertion reports it.
         */
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
