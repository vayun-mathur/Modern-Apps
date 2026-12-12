package com.vayunmathur.games.arrows.ui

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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Effect tests: tapping an arrow must change observable board state, not just keep the
 * board on screen. The board exposes one TalkBack node per arrow ("Arrow pointing … at
 * row …, column …"), a single hearts description ("3 hearts left") and polite live-region
 * feedback for blocked / cleared / out-of-hearts outcomes, so the effect of a tap is read
 * straight from the accessibility tree before vs after:
 *
 *  - a clearable arrow flies off: the arrow-description set loses that arrow;
 *  - a blocked arrow costs a heart and raises the one-time blocked feedback:
 *    the hearts description drops and/or the "Blocked — lose …" hint appears.
 *
 * Either outcome is a real state change; asserting only that "Levels" stayed visible
 * (as the older journey tests do) would pass even if the tap did nothing.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on hidden
 * InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun tapArrow_changesBoardOrHeartsState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        launch(device, targetContext, packageName, instrumentation.uiAutomation)

        val arrowsBefore = arrowDescriptions(device)
        assertTrue("no arrow cells on the board to tap", arrowsBefore.isNotEmpty())
        val heartsBefore = heartsDescription(device)

        // Tap the first arrow in tree order (top-left-most as composed).
        device.findObjects(By.descContains(ARROW_DESC)).first().click()

        val changed = waitUntil(EFFECT_TIMEOUT_MS) {
            arrowDescriptions(device) != arrowsBefore ||
                heartsDescription(device) != heartsBefore ||
                feedbackVisible(device)
        }
        assertTrue(
            "tapping an arrow changed nothing: arrows=$arrowsBefore hearts=$heartsBefore " +
                "after arrows=${arrowDescriptions(device)} hearts=${heartsDescription(device)}",
            changed,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun tapThenRestart_restoresArrowsAndHearts() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        launch(device, targetContext, packageName, instrumentation.uiAutomation)

        val arrowsBefore = arrowDescriptions(device)
        assertTrue("no arrow cells on the board to tap", arrowsBefore.isNotEmpty())
        val heartsBefore = heartsDescription(device)

        device.findObjects(By.descContains(ARROW_DESC)).first().click()
        waitUntil(EFFECT_TIMEOUT_MS) {
            arrowDescriptions(device) != arrowsBefore ||
                heartsDescription(device) != heartsBefore ||
                feedbackVisible(device)
        }

        // Restart is an OutlinedButton labelled "Restart"; with progress on the board it
        // first asks "Restart this board?" and the confirm button repeats the label.
        val restart = device.wait(Until.findObject(By.text(RESTART_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("restart button never appeared", restart)
        restart!!.click()
        val confirmTitle = device.wait(Until.findObject(By.text(RESTART_CONFIRM_TITLE)), GATE_TIMEOUT_MS)
        if (confirmTitle != null) {
            val confirm = device.findObjects(By.text(RESTART_BUTTON)).lastOrNull()
            assertNotNull("restart confirm dialog has no confirm button", confirm)
            confirm!!.click()
        }

        val restored = waitUntil(EFFECT_TIMEOUT_MS) {
            arrowDescriptions(device) == arrowsBefore && heartsDescription(device) == heartsBefore
        }
        assertTrue(
            "restart did not restore the board: before arrows=$arrowsBefore hearts=$heartsBefore " +
                "after arrows=${arrowDescriptions(device)} hearts=${heartsDescription(device)}",
            restored,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launch(
        device: UiDevice,
        targetContext: android.content.Context,
        packageName: String,
        uiAutomation: UiAutomation,
    ) {
        grantAllRequestedPermissions(uiAutomation, targetContext.packageManager, packageName)
        val intent = requireNotNull(
            targetContext.packageManager.getLaunchIntentForPackage(packageName),
        ) { "no launcher intent for $packageName" }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "arrows board never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(MODE_LEVELS_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "no arrow cells appeared; the board did not finish generating",
            device.wait(Until.findObject(By.descContains(ARROW_DESC)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Every arrow's content description, in tree order; a cleared arrow drops out. */
    private fun arrowDescriptions(device: UiDevice): List<String> =
        device.findObjects(By.descContains(ARROW_DESC)).mapNotNull { it.contentDescription }

    /** The hearts row is one merged node: "3 hearts left" / "1 heart left". */
    private fun heartsDescription(device: UiDevice): String? =
        device.findObject(By.descContains(HEARTS_DESC))?.contentDescription

    /** Live-region feedback that only appears after a tap resolves. */
    private fun feedbackVisible(device: UiDevice): Boolean =
        device.findObject(By.textContains(BLOCKED_HINT)) != null ||
            device.findObject(By.text(BOARD_CLEARED)) != null ||
            device.findObject(By.text(OUT_OF_HEARTS)) != null

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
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
                // Shell pipe failed: the content assertions below report it.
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
        private const val EFFECT_TIMEOUT_MS = 10_000L
        private const val POLL_MS = 250L
        private const val MODE_LEVELS_LABEL = "Levels"
        private const val RESTART_BUTTON = "Restart"
        private const val RESTART_CONFIRM_TITLE = "Restart this board?"
        private const val ARROW_DESC = "Arrow pointing"
        private const val HEARTS_DESC = "hearts left"
        private const val BLOCKED_HINT = "Blocked — lose"
        private const val BOARD_CLEARED = "Board Cleared!"
        private const val OUT_OF_HEARTS = "Out of hearts!"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
