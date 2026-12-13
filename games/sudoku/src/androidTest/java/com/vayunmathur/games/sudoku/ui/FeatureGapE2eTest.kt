package com.vayunmathur.games.sudoku.ui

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
 * Feature-gap e2e: choosing a non-default board size + difficulty on the home
 * config before starting, which the sibling tests never change (they accept
 * the 9x9 Medium defaults).
 *
 * The home screen carries the config inline ("Board size" / "Difficulty"
 * segmented rows above its New Game button — there is no config dialog in the
 * current HomeScreen). After starting, the grid itself is only observable via
 * its cell content descriptions ("Row 1, column 1, …") and the board chrome
 * (Hint / Erase), so those are asserted; the dealt digits are generated per
 * game and are not asserted.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun homeConfig_twelveByTwelveExpert_newGame_showsGridChrome() {
        val (device, packageName) = launchApp()

        val newGame = device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("sudoku home never appeared; the app may have crashed on launch", newGame)

        // Visible config labels prove the config section rendered before any change.
        assertNotNull(
            "board size config never appeared on sudoku home",
            device.wait(Until.findObject(By.text(BOARD_SIZE_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "difficulty config never appeared on sudoku home",
            device.wait(Until.findObject(By.text(DIFFICULTY_LABEL)), CONTENT_TIMEOUT_MS),
        )

        // Non-default config: largest board + hardest difficulty.
        val size = device.wait(Until.findObject(By.text(SIZE_TWELVE_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("12x12 size option never appeared", size)
        size!!.click()
        val difficulty = device.wait(Until.findObject(By.text(DIFFICULTY_EXPERT_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("expert difficulty option never appeared", difficulty)
        difficulty!!.click()

        newGame!!.click()

        // Dealt grid: first cell description + board action chrome.
        assertNotNull(
            "sudoku grid cell never appeared after starting a 12x12 expert game",
            device.wait(Until.findObject(By.descContains(CELL_DESC_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "hint button never appeared on the sudoku board",
            device.wait(Until.findObject(By.text(HINT_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "erase button never appeared on the sudoku board",
            device.wait(Until.findObject(By.text(ERASE_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun homeConfig_sixBySixEasy_newGame_showsGridChrome() {
        val (device, packageName) = launchApp()

        val newGame = device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("sudoku home never appeared; the app may have crashed on launch", newGame)

        // Opposite corner of the config space: smallest board + easiest difficulty.
        val size = device.wait(Until.findObject(By.text(SIZE_SIX_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("6x6 size option never appeared", size)
        size!!.click()
        val difficulty = device.wait(Until.findObject(By.text(DIFFICULTY_EASY_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("easy difficulty option never appeared", difficulty)
        difficulty!!.click()

        newGame!!.click()

        assertNotNull(
            "sudoku grid cell never appeared after starting a 6x6 easy game",
            device.wait(Until.findObject(By.descContains(CELL_DESC_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "hint button never appeared on the sudoku board",
            device.wait(Until.findObject(By.text(HINT_BUTTON)), CONTENT_TIMEOUT_MS),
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
        private const val NEW_GAME_BUTTON = "New Game"
        private const val BOARD_SIZE_LABEL = "Board size"
        private const val DIFFICULTY_LABEL = "Difficulty"
        private const val SIZE_SIX_LABEL = "6x6"
        private const val SIZE_TWELVE_LABEL = "12x12"
        private const val DIFFICULTY_EASY_LABEL = "Easy"
        private const val DIFFICULTY_EXPERT_LABEL = "Expert"
        private const val HINT_BUTTON = "Hint"
        private const val ERASE_BUTTON = "Erase"
        private const val CELL_DESC_PREFIX = "Row 1, column 1"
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
