package com.vayunmathur.games.unblockjam.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.BOARD_COMPLETED
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.BOARD_NEXT_PUZZLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.BOARD_RESTART
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.BOARD_UNDO
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DIALOG_CANCEL
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.EFFECT_TIMEOUT_MS
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.LEVEL_SELECT_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.ORIGINAL_PACK_NAME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.RESTART_DIALOG_MESSAGE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.RESTART_DIALOG_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.SHORT_ABSENCE_MS
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.dialogConfirmRestartButton
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.dismissAchievementToastsIfPresent
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.findBlock
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.launchCleanApp
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.openLevel
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.openPack
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.readMoveCount
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.readPuzzleNumber
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.relaunchPreservingState
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.solveOriginalPackPuzzle1
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.swipeBlockByCells
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.topBarBackButton
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.waitUntil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage of board gameplay: blocked and off-axis drag guards,
 * same-block drag folding, multi-step Undo, Restart confirmation dialog
 * Cancel and Confirm paths, full win flow with best-score persistence, and
 * in-progress board restoration across restart.
 */
@RunWith(AndroidJUnit4::class)
class BoardGameplayAndDialogsE2eTest {
    @Test
    fun blockedAndOffAxisDrags_doNotMoveBlocksOrIncrementMoves() {
        val session = launchCleanApp()
        val device = session.device

        openPack(device, ORIGINAL_PACK_NAME)
        openLevel(device, 1)

        val targetDesc = "Target block, 2 by 1, at row 2, column 1"
        val blockerDesc = "Block, 1 by 2, at row 1, column 3"
        val target = findBlock(device, targetDesc)
        val blocker = findBlock(device, blockerDesc)
        assertNotNull("target block missing", target)
        assertNotNull("vertical blocker missing", blocker)

        // Target is blocked on the right by the vertical block at column 3.
        swipeBlockByCells(session, target!!, deltaCols = 2, deltaRows = 0)
        // Vertical blocker cannot slide horizontally (off-axis).
        swipeBlockByCells(session, blocker!!, deltaCols = -1, deltaRows = 0)

        assertNotNull("blocked target should stay at row 2, column 1", findBlock(device, targetDesc))
        assertNotNull("off-axis blocker should stay at row 1, column 3", findBlock(device, blockerDesc))
        assertEquals(0, readMoveCount(device))
        assertFalse("Undo must stay disabled with no valid moves", device.findObject(By.text(BOARD_UNDO))!!.isEnabled)
        assertFalse(
            "Restart must stay disabled with no valid moves",
            device.findObject(By.text(BOARD_RESTART))!!.isEnabled,
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun slideBlocks_foldsSameBlockDrags_andUndoRevertsEachMove() {
        val session = launchCleanApp()
        val device = session.device

        openPack(device, ORIGINAL_PACK_NAME)
        openLevel(device, 1)

        assertEquals(0, readMoveCount(device))
        assertFalse(device.findObject(By.text(BOARD_UNDO))!!.isEnabled)
        assertFalse(device.findObject(By.text(BOARD_RESTART))!!.isEnabled)

        // Move 1, step A: slide vertical block down 1 cell (row 1 -> row 2).
        swipeBlockByCells(session, findBlock(device, "Block, 1 by 2, at row 1, column 3")!!, 0, 1)
        assertTrue(
            "vertical block did not slide to row 2, column 3",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Block, 1 by 2, at row 2, column 3") != null && readMoveCount(device) == 1
            },
        )
        assertTrue("Undo must enable after first move", device.findObject(By.text(BOARD_UNDO))!!.isEnabled)
        assertTrue("Restart must enable after first move", device.findObject(By.text(BOARD_RESTART))!!.isEnabled)

        // Move 1, step B: slide the SAME block down 1 more cell (row 2 -> row 3); moves stay 1.
        swipeBlockByCells(session, findBlock(device, "Block, 1 by 2, at row 2, column 3")!!, 0, 1)
        assertTrue(
            "consecutive drag on same block should keep move count at 1",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Block, 1 by 2, at row 3, column 3") != null && readMoveCount(device) == 1
            },
        )

        // Move 2: slide target block right 1 cell (column 1 -> column 2).
        swipeBlockByCells(session, findBlock(device, "Target block, 2 by 1, at row 2, column 1")!!, 1, 0)
        assertTrue(
            "target block did not slide to row 2, column 2",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Target block, 2 by 1, at row 2, column 2") != null && readMoveCount(device) == 2
            },
        )

        // Undo 1: target block reverts to column 1, moves drop to 1.
        device.findObject(By.text(BOARD_UNDO))!!.click()
        assertTrue(
            "first Undo did not revert target block to column 1",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Target block, 2 by 1, at row 2, column 1") != null && readMoveCount(device) == 1
            },
        )

        // Undo 2: vertical block reverts all the way to row 1, moves drop to 0, buttons disable.
        device.findObject(By.text(BOARD_UNDO))!!.click()
        assertTrue(
            "second Undo did not revert vertical block to row 1, column 3",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Block, 1 by 2, at row 1, column 3") != null && readMoveCount(device) == 0
            },
        )
        assertFalse("Undo should disable once history is empty", device.findObject(By.text(BOARD_UNDO))!!.isEnabled)
        assertFalse(
            "Restart should disable once history is empty",
            device.findObject(By.text(BOARD_RESTART))!!.isEnabled,
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun restartDialog_cancelPreservesBoard_confirmResetsToInitialState() {
        val session = launchCleanApp()
        val device = session.device

        openPack(device, ORIGINAL_PACK_NAME)
        openLevel(device, 2)

        // Make two distinct moves on Original Pack puzzle 2.
        swipeBlockByCells(session, findBlock(device, "Block, 2 by 1, at row 3, column 2")!!, -1, 0)
        assertTrue(
            "horizontal blocker did not move to row 3, column 1",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Block, 2 by 1, at row 3, column 1") != null && readMoveCount(device) == 1
            },
        )
        swipeBlockByCells(session, findBlock(device, "Block, 1 by 2, at row 1, column 3")!!, 0, 2)
        assertTrue(
            "vertical blocker did not move to row 3, column 3",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Block, 1 by 2, at row 3, column 3") != null && readMoveCount(device) == 2
            },
        )

        // Open Restart confirmation dialog and choose Cancel.
        device.findObject(By.text(BOARD_RESTART))!!.click()
        assertNotNull(
            "Restart dialog title never appeared",
            device.wait(Until.findObject(By.text(RESTART_DIALOG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Restart dialog message never appeared",
            device.findObject(By.text(RESTART_DIALOG_MESSAGE)),
        )
        device.findObject(By.text(DIALOG_CANCEL))!!.click()
        assertTrue(
            "Restart dialog did not dismiss on Cancel",
            waitUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.text(RESTART_DIALOG_TITLE)) == null },
        )
        assertEquals("Cancel must keep move count intact", 2, readMoveCount(device))
        assertNotNull(findBlock(device, "Block, 2 by 1, at row 3, column 1"))
        assertNotNull(findBlock(device, "Block, 1 by 2, at row 3, column 3"))

        // Re-open Restart confirmation dialog and choose Confirm ("Restart").
        device.findObject(By.text(BOARD_RESTART))!!.click()
        assertNotNull(
            "Restart dialog did not re-open",
            device.wait(Until.findObject(By.text(RESTART_DIALOG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val confirmButton = dialogConfirmRestartButton(device)
        assertNotNull("Restart confirm button missing in dialog", confirmButton)
        confirmButton!!.click()

        assertTrue(
            "Confirming Restart did not reset board and move count to 0",
            waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(RESTART_DIALOG_TITLE)) == null &&
                    readMoveCount(device) == 0 &&
                    findBlock(device, "Block, 2 by 1, at row 3, column 2") != null &&
                    findBlock(device, "Block, 1 by 2, at row 1, column 3") != null
            },
        )
        assertFalse("Undo should disable after restart", device.findObject(By.text(BOARD_UNDO))!!.isEnabled)
        assertFalse("Restart should disable after restart", device.findObject(By.text(BOARD_RESTART))!!.isEnabled)
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun solvePuzzle_showsWinChrome_recordsBestScore_andAdvancesToNextPuzzle() {
        val session = launchCleanApp()
        val device = session.device

        openPack(device, ORIGINAL_PACK_NAME)
        openLevel(device, 1)
        solveOriginalPackPuzzle1(session)

        assertNotNull(
            "Next Puzzle button missing on won board",
            device.wait(Until.findObject(By.text(BOARD_NEXT_PUZZLE)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "Undo should be replaced once the puzzle is won",
            device.wait(Until.findObject(By.text(BOARD_UNDO)), SHORT_ABSENCE_MS),
        )
        assertNotNull(
            "Completed badge missing in LevelPickerBox after win",
            device.wait(Until.findObject(By.text(BOARD_COMPLETED)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Best score readout did not update to Best 2 · Par 2",
            device.wait(Until.findObject(By.text("Best 2 \u00B7 Par 2")), CONTENT_TIMEOUT_MS),
        )

        // Tap Next Puzzle -> advances cleanly to Puzzle 2 with fresh state.
        device.findObject(By.text(BOARD_NEXT_PUZZLE))!!.click()
        assertTrue(
            "Next Puzzle did not navigate to puzzle 2",
            waitUntil(EFFECT_TIMEOUT_MS) { readPuzzleNumber(device) == 2 && readMoveCount(device) == 0 },
        )
        assertNotNull(
            "Undo should return on the next unplayed puzzle",
            device.wait(Until.findObject(By.text(BOARD_UNDO)), CONTENT_TIMEOUT_MS),
        )

        // Go back to Puzzle Select and re-enter Puzzle 1: restarts playable while keeping Best 2.
        dismissAchievementToastsIfPresent(device)
        device.pressBack()
        assertNotNull(
            "Back from puzzle 2 did not return to Puzzle Select",
            device.wait(Until.findObject(By.text(LEVEL_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        openLevel(device, 1)
        assertEquals(0, readMoveCount(device))
        assertNotNull(
            "re-entering solved puzzle 1 should start a fresh playable board",
            device.wait(Until.findObject(By.text(BOARD_UNDO)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "persisted best score missing on re-entering puzzle 1",
            device.wait(Until.findObject(By.text("Best 2 \u00B7 Par 2")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun inProgressBoard_persistsAcrossBackNavigationAndAppRelaunch() {
        val session = launchCleanApp()
        val device = session.device

        openPack(device, ORIGINAL_PACK_NAME)
        openLevel(device, 2)

        swipeBlockByCells(session, findBlock(device, "Block, 2 by 1, at row 3, column 2")!!, -1, 0)
        assertTrue(
            "move did not commit before leaving board",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Block, 2 by 1, at row 3, column 1") != null && readMoveCount(device) == 1
            },
        )

        topBarBackButton(device)!!.click()
        assertNotNull(
            "did not return to Puzzle Select",
            device.wait(Until.findObject(By.text(LEVEL_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )

        // Relaunch app without clearing storage and return to Original Pack puzzle 2.
        relaunchPreservingState(session)
        openPack(device, ORIGINAL_PACK_NAME)
        openLevel(device, 2)

        assertNotNull(
            "in-progress block position was not restored after relaunch",
            device.wait(Until.findObject(By.desc("Block, 2 by 1, at row 3, column 1")), CONTENT_TIMEOUT_MS),
        )
        assertEquals("in-progress move count was not restored after relaunch", 1, readMoveCount(device))
        val undo = device.findObject(By.text(BOARD_UNDO))
        assertNotNull(undo)
        assertTrue("restored in-progress board must keep Undo history", undo!!.isEnabled)

        undo.click()
        assertTrue(
            "Undo on restored board did not revert to initial position",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Block, 2 by 1, at row 3, column 2") != null && readMoveCount(device) == 0
            },
        )
        assertEquals(session.packageName, device.currentPackageName)
    }
}
