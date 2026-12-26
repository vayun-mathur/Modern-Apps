package com.vayunmathur.games.wordmaker.ui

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
 * Feature-gap e2e: the competitive lobby, which the sibling tests never enter
 * (they stay on the casual crossword board).
 *
 * Honest state: the lobby is shown instead of the board only while the mode
 * is competitive and no competitive level is active. If a competitive level
 * is already in progress on the device, switching mode lands back on that
 * board, not the lobby — so this test asserts the lobby only from its fixed
 * chrome (the "Difficulty" heading and the "Start" button). The score line
 * is dynamic ("Score: N") and is matched by prefix, never by value; no word,
 * letter, or crossword state is asserted.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun competitiveMode_openLobby_showsLobbyChrome_honestStateOnly() {
        val (device, packageName) = launchApp()

        // Casual board first: the letter wheel proves the game loaded.
        assertNotNull(
            "wordmaker board never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.desc(SHUFFLE_BUTTON_DESC)), CONTENT_TIMEOUT_MS),
        )

        // Open the mode chooser from its top-bar button ("Level N" title).
        val chooser = device.wait(Until.findObject(By.textStartsWith(LEVEL_TITLE_PREFIX)), CONTENT_TIMEOUT_MS)
        assertNotNull("mode chooser never appeared on the wordmaker board", chooser)
        chooser!!.click()

        val competitiveOption =
            device.wait(Until.findObject(By.text(MODE_COMPETITIVE_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("competitive mode option never appeared in the mode menu", competitiveOption)
        competitiveOption!!.click()

        // Lobby chrome: difficulty picker heading + Start button.
        assertNotNull(
            "competitive lobby never appeared after switching to Competitive",
            device.wait(Until.findObject(By.text(DIFFICULTY_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "competitive start button never appeared in the lobby",
            device.wait(Until.findObject(By.text(START_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "competitive score line never appeared in the lobby",
            device.wait(Until.findObject(By.textStartsWith(SCORE_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun competitiveLobby_startButton_isPresentAndStaysInApp_boardStateNotObservable() {
        val (device, packageName) = launchApp()

        assertNotNull(
            "wordmaker board never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.desc(SHUFFLE_BUTTON_DESC)), CONTENT_TIMEOUT_MS),
        )
        val chooser = device.wait(Until.findObject(By.textStartsWith(LEVEL_TITLE_PREFIX)), CONTENT_TIMEOUT_MS)
        assertNotNull("mode chooser never appeared on the wordmaker board", chooser)
        chooser!!.click()
        val competitiveOption =
            device.wait(Until.findObject(By.text(MODE_COMPETITIVE_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("competitive mode option never appeared in the mode menu", competitiveOption)
        competitiveOption!!.click()

        val start = device.wait(Until.findObject(By.text(START_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("competitive start button never appeared in the lobby", start)
        start!!.click()

        // Starting deals a timed competitive level onto the crossword board;
        // its letters are generated, so the honest observable is the wheel
        // returning (the board is back) rather than any word state.
        assertNotNull(
            "competitive board never appeared after pressing Start in the lobby",
            device.wait(Until.findObject(By.desc(SHUFFLE_BUTTON_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launchApp(): Pair<UiDevice, String> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        WordMakerE2eHarness.resetAppState(targetContext)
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
        private const val SHUFFLE_BUTTON_DESC = "Shuffle"
        private const val LEVEL_TITLE_PREFIX = "Level"
        private const val MODE_COMPETITIVE_LABEL = "Competitive"
        private const val DIFFICULTY_LABEL = "Difficulty"
        private const val START_BUTTON = "Start"
        private const val SCORE_PREFIX = "Score:"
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
