package com.vayunmathur.games.chess.ui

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
 * Feature-gap e2e: the Puzzles and Learn tabs, which FullE2eTest/GamePlayTest
 * never leave the Offline Play tab to visit.
 *
 * There is no separate puzzle list: the Puzzles tab opens a puzzle directly,
 * so the honest observable is the puzzle chrome ("Show Solution" / "Your turn
 * — find the best move."), not a list row. The board itself renders pieces as
 * canvas/semantics glyphs whose position is puzzle-dependent, so no
 * board-state assertion is made — only the visible puzzle chrome is asserted,
 * as the test names say.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun puzzlesTab_openPuzzle_showsPuzzleChrome_boardStateNotObservable() {
        val (device, packageName) = launchApp()

        // Home marker: chess boots onto the offline board behind the tab bar.
        assertNotNull(
            "offline tab never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(OFFLINE_TAB_LABEL)), CONTENT_TIMEOUT_MS),
        )

        val puzzlesTab = device.wait(Until.findObject(By.text(PUZZLES_TAB_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("puzzles tab never appeared", puzzlesTab)
        puzzlesTab!!.click()

        // The tab opens a puzzle directly: its solving chrome is the marker.
        assertNotNull(
            "puzzle chrome never appeared after opening the Puzzles tab",
            device.wait(Until.findObject(By.text(SHOW_SOLUTION_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "puzzle prompt never appeared after opening the Puzzles tab",
            device.wait(Until.findObject(By.text(PUZZLE_PROMPT)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun learnTab_showsLearnStageList() {
        val (device, packageName) = launchApp()

        assertNotNull(
            "offline tab never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(OFFLINE_TAB_LABEL)), CONTENT_TIMEOUT_MS),
        )

        val learnTab = device.wait(Until.findObject(By.text(LEARN_TAB_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("learn tab never appeared", learnTab)
        learnTab!!.click()

        // First bundled learn category (learn.json, fixed asset): the list
        // header proves the staged Learn list rendered.
        assertNotNull(
            "learn stage list never appeared after opening the Learn tab",
            device.wait(Until.findObject(By.text(FIRST_LEARN_CATEGORY)), CONTENT_TIMEOUT_MS),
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
        private const val OFFLINE_TAB_LABEL = "Offline Play"
        private const val PUZZLES_TAB_LABEL = "Puzzles"
        private const val LEARN_TAB_LABEL = "Learn"
        private const val SHOW_SOLUTION_BUTTON = "Show Solution"
        private const val PUZZLE_PROMPT = "Your turn — find the best move."
        private const val FIRST_LEARN_CATEGORY = "Chess pieces"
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
