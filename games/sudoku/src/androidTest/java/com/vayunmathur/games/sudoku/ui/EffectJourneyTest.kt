package com.vayunmathur.games.sudoku.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect journey: entering a digit changes the cell, pencil mode changes the cell state, undo removes it.
 *
 * A sudoku cell's content description is "Row R, column C, <value or empty>" and its accessibility
 * state carries "entered" / "notes ..." (see SudokuGrid.cellStateDescription), so every assertion
 * below reads the board's own spoken state rather than checking the screen merely stayed up.
 * Classic mode accepts any digit silently, so digit 5 on an empty cell is deterministic.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on hidden InputManager
 * APIs that no longer exist on current releases. Text polling works for Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class EffectJourneyTest {

    @Test
    fun enterDigit_pencilNote_undo_cellStateChangesEachTime() {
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
        assertNotNull("sudoku home never appeared; the app may have crashed on launch", newGame)
        newGame!!.click()
        clickDialogButton(device, NEW_PUZZLE_TITLE, NEW_GAME_BUTTON, CONTENT_TIMEOUT_MS)
        assertNotNull(
            "sudoku board never appeared after starting a puzzle",
            device.wait(Until.findObject(By.text(ERASE_BUTTON)), CONTENT_TIMEOUT_MS),
        )

        // An empty, non-given cell: its description ends in ", empty".
        val emptyCell = device.wait(Until.findObject(By.descContains(EMPTY_SUFFIX)), CONTENT_TIMEOUT_MS)
        assertNotNull("no empty sudoku cell appeared to write in", emptyCell)
        val cellDesc = emptyCell!!.contentDescription
        val positionDesc = cellDesc.removeSuffix(EMPTY_SUFFIX)
        emptyCell.click()

        // Effect 1: entering digit 5 rewrites the cell description from "..., empty" to "..., 5".
        val digitKey = device.wait(Until.findObject(By.desc(ENTER_FIVE)), CONTENT_TIMEOUT_MS)
        assertNotNull("digit key 5 never appeared on the number pad", digitKey)
        digitKey!!.click()
        assertTrue(
            "cell did not show digit 5 after entering it (still looking for '$positionDesc, 5')",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.desc("$positionDesc, 5")) != null },
        )
        assertTrue(
            "entered digit was not spoken as entered state for $positionDesc",
            pollUntil(SHORT_TIMEOUT_MS) { stateOf(instrumentation, cellDescPrefix(positionDesc))?.contains(ENTERED_STATE) == true },
        )

        // Effect 2: Undo removes the digit; the cell reads empty again.
        val undo = device.wait(Until.findObject(By.text(UNDO_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("undo button never appeared on the sudoku board", undo)
        undo!!.click()
        assertTrue(
            "undo did not clear digit 5 from $positionDesc",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.desc(cellDesc)) != null },
        )

        // Effect 3: Notes (pencil) mode — the same key becomes "Note 3" and the cell state, not
        // its value, gains the pencil mark, proving the mode had a board effect.
        val notes = device.wait(Until.findObject(By.text(NOTES_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("notes toggle never appeared on the sudoku board", notes)
        notes!!.click()
        val noteKey = device.wait(Until.findObject(By.desc(NOTE_THREE)), CONTENT_TIMEOUT_MS)
        assertNotNull("notes mode did not relabel the digit keys (no 'Note 3' key)", noteKey)
        device.findObject(By.desc(cellDesc))!!.click()
        noteKey.click()
        assertTrue(
            "pencil mark 3 did not appear in the cell state for $positionDesc",
            pollUntil(CONTENT_TIMEOUT_MS) {
                stateOf(instrumentation, cellDescPrefix(positionDesc))?.contains("$NOTES_STATE 3") == true
            },
        )
        // Leaving the cell empty of a value is part of the pencil contract.
        assertNotNull(
            "pencil mode wrote a real digit into $positionDesc",
            device.findObject(By.desc(cellDesc)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    /**
     * The accessibility state description of the node whose content description starts with
     * [descPrefix], read from the live window tree (screenshot-independent UI state).
     * UiObject2 exposes no state description, so this walks AccessibilityNodeInfo directly.
     */
    private fun stateOf(
        instrumentation: android.app.Instrumentation,
        descPrefix: String,
    ): String? {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val desc = node.contentDescription?.toString()
            if (desc != null && desc.startsWith(descPrefix)) {
                return node.stateDescription?.toString()
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    /** "Row 1, column 1" part of a cell description, used to look its state up in the a11y tree. */
    private fun cellDescPrefix(positionDesc: String): String = positionDesc

    /** Polls [condition] until it holds or [timeoutMs] elapses; returns the final value. */
    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }


    /**
     * Clicks [buttonText] inside the dialog titled [dialogTitle].
     *
     * The confirm button can duplicate a label behind the scrim, so a plain text search may return
     * the background node. Walking up from the unique dialog title stays inside the dialog subtree.
     */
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
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val DIALOG_PARENT_DEPTH = 8
        private const val NEW_GAME_BUTTON = "New Game"
        private const val NEW_PUZZLE_TITLE = "New Puzzle"
        private const val ERASE_BUTTON = "Erase"
        private const val UNDO_BUTTON = "Undo"
        private const val NOTES_BUTTON = "Notes"
        private const val ENTER_FIVE = "Enter 5"
        private const val NOTE_THREE = "Note 3"
        private const val EMPTY_SUFFIX = ", empty"
        private const val ENTERED_STATE = "entered"
        private const val NOTES_STATE = "notes"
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
