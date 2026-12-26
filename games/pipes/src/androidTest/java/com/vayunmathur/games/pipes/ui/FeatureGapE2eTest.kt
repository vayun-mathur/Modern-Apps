package com.vayunmathur.games.pipes.ui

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
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Feature-gap e2e: the Daily challenge, which the sibling tests never open
 * (they play a bundled pack level).
 *
 * The daily pack is date-seeded (same date, same boards on every device), but
 * the board renders pipes on a canvas; the honest observable after opening a
 * daily level is the board chrome (Moves / Undo), not any pipe state. The
 * daily selector's own title and level tiles are plain text and are asserted
 * directly.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun dailyCard_openDailySelector_showsDailyLevels() {
        val (device, packageName) = launchApp()

        assertNotNull(
            "pipes pack list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )

        val dailyCard = device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS)
        assertNotNull("daily challenge card never appeared on the pack list", dailyCard)
        dailyCard!!.click()

        // Daily selector: its title and the first daily level tile.
        assertNotNull(
            "daily selector never appeared after opening the daily card",
            device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "first daily level tile never appeared",
            device.wait(Until.findObject(By.text(FIRST_LEVEL_CELL)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun dailyLevel_openFirstDaily_showsBoardChrome_pipeStateNotObservable() {
        val (device, packageName) = launchApp()

        assertNotNull(
            "pipes pack list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val dailyCard = device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS)
        assertNotNull("daily challenge card never appeared on the pack list", dailyCard)
        dailyCard!!.click()

        val level = device.wait(Until.findObject(By.text(FIRST_LEVEL_CELL)), CONTENT_TIMEOUT_MS)
        assertNotNull("first daily level tile never appeared", level)
        level!!.click()

        // Daily board chrome: Moves counter and Undo action. Pipe layout is
        // canvas-drawn and date-seeded, so no pipe state is asserted.
        assertNotNull(
            "daily board never appeared after opening the first daily level",
            device.wait(Until.findObject(By.text(BOARD_MOVES)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "undo action never appeared on the daily board",
            device.wait(Until.findObject(By.text(BOARD_UNDO)), CONTENT_TIMEOUT_MS),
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
        private const val PACK_SELECT_TITLE = "Pack Select"
        private const val DAILY_CHALLENGE_TITLE = "Daily Challenge"
        private const val FIRST_LEVEL_CELL = "1"
        private const val BOARD_MOVES = "Moves"
        private const val BOARD_UNDO = "Undo"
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
