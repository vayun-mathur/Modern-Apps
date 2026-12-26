package com.vayunmathur.games.minesweeper.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Effect journey: digging uncovers cells, flag mode plants a flag — board state, not screen presence.
 *
 * A cell's description is "Row R, column C, <Covered|Flagged|Empty|N mines nearby|Mine>" (MineFieldGrid),
 * so the uncovered count is the covered-cell count in the live UI tree. The first dig is guaranteed
 * safe (mines are laid after it), so the covered count must strictly fall. Flag mode then turns a
 * still-covered cell's description to "Flagged".
 */
@RunWith(AndroidJUnit4::class)
class EffectJourneyTest {
    @Test
    fun dig_uncoversCells_flagMode_plantsFlag() {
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
        val newGame = device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("minesweeper home never appeared; the app may have crashed on launch", newGame)
        newGame!!.click()
        clickDialogButton(device, NEW_FIELD_TITLE, NEW_GAME_BUTTON, CONTENT_TIMEOUT_MS)
        assertNotNull(
            "minesweeper field never appeared after dealing a new field",
            device.wait(Until.findObject(By.text(DIG_BUTTON)), CONTENT_TIMEOUT_MS),
        )

        val coveredBefore = device.findObjects(By.descContains(COVERED_SUFFIX)).size
        assertTrue("field dealt with no covered cells", coveredBefore > 0)

        // Effect 1: dig the top-left cell; at least one cell must leave the Covered state and a
        // revealed state (Empty or a mine count) must appear in the tree.
        val cell = device.wait(Until.findObject(By.desc(FIRST_CELL_COVERED)), CONTENT_TIMEOUT_MS)
        assertNotNull("no covered minesweeper cell appeared to dig", cell)
        cell!!.click()
        assertTrue(
            "digging uncovered nothing: covered count stayed $coveredBefore",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObjects(By.descContains(COVERED_SUFFIX)).size < coveredBefore &&
                    (
                        device.findObject(By.descContains(EMPTY_STATE)) != null ||
                            device.findObject(By.descContains(MINES_NEARBY)) != null
                    )
            },
        )

        // Effect 2: flag mode — a still-covered cell gains the Flagged state.
        val flagMode = MinesweeperE2eHarness.waitObject(device, By.text(FLAG_BUTTON), CONTENT_TIMEOUT_MS)
        assertNotNull("flag tap-mode never appeared on the field", flagMode)
        flagMode!!.click()
        MinesweeperE2eHarness.clearCache()
        val covered =
            device
                .findObjects(By.descContains(COVERED_SUFFIX))
                .filter { it.contentDescription?.endsWith(COVERED_SUFFIX) == true }
        assertTrue("no covered cell left to flag", covered.isNotEmpty())
        val target = covered.first()
        val position = target.contentDescription.removeSuffix(COVERED_SUFFIX)
        target.click()
        assertTrue(
            "flag mode did not flag $position",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.desc(position + FLAGGED_SUFFIX)) != null },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            MinesweeperE2eHarness.clearCache()
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        MinesweeperE2eHarness.clearCache()
        return condition()
    }

    private fun clickDialogButton(
        device: UiDevice,
        dialogTitle: String,
        buttonText: String,
        timeoutMs: Long,
    ) {
        val title = device.wait(Until.findObject(By.text(dialogTitle)), timeoutMs)
        assertNotNull("config dialog $dialogTitle never appeared", title)
        var node = title!!.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("button $buttonText not inside $dialogTitle dialog")
            val match = findTextInTree(current, buttonText)
            if (match != null) {
                match.click()
                return
            }
            node = current.parent
        }
        throw AssertionError("button $buttonText not inside $dialogTitle dialog")
    }

    private fun findTextInTree(
        root: UiObject2,
        text: String,
    ): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) return node
            queue.addAll(node.children)
        }
        return null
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
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val DIALOG_PARENT_DEPTH = 8
        private const val NEW_GAME_BUTTON = "New Game"
        private const val NEW_FIELD_TITLE = "New Field"
        private const val DIG_BUTTON = "Dig"
        private const val FLAG_BUTTON = "Flag"
        private const val FIRST_CELL_COVERED = "Row 1, column 1, Covered"
        private const val COVERED_SUFFIX = ", Covered"
        private const val FLAGGED_SUFFIX = ", Flagged"
        private const val EMPTY_STATE = ", Empty"
        private const val MINES_NEARBY = "mine"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
