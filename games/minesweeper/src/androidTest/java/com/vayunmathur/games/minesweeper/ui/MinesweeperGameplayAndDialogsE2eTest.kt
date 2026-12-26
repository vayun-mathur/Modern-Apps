package com.vayunmathur.games.minesweeper.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.minesweeper.data.BoardSize
import com.vayunmathur.games.minesweeper.data.Difficulty
import com.vayunmathur.games.minesweeper.data.GameConfig
import com.vayunmathur.games.minesweeper.data.InProgressField
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.BACK_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.BOOM_TITLE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.CANCEL_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.CONFIRM_GIVE_UP_MESSAGE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.CONFIRM_GIVE_UP_TITLE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.CONFIRM_NEW_FIELD_MESSAGE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.CONFIRM_NEW_FIELD_TITLE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.CONTINUE_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.COVERED_SUFFIX
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.DIFF_EASY
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.DIFF_EXPERT
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.DIFF_MEDIUM
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.DIG_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.EFFECT_TIMEOUT_MS
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.EMPTY_SUFFIX
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.FIRST_CELL_COVERED
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.FLAGGED_SUFFIX
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.FLAG_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.GAME_TIME_LABEL
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.GIVE_UP_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.HINT_DIG_MODE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.HINT_FLAG_MODE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.NEW_FIELD_TITLE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.NEW_GAME_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.PLAY_AGAIN_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.SHORT_WAIT_MS
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.SHOW_RESULT_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.SIZE_SMALL
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.VIEW_BOARD_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.cellByPosition
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.clearCache
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.clearPersistedState
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.clickDialogButton
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.coveredCount
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.elapsedTimeDescription
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.isResultOverlayVisible
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.launchFresh
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.parseCells
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.pollUntil
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.startFieldFromHome
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.waitObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for Minesweeper board gameplay, tap-mode switching,
 * flagging/unflagging/long-press/over-flagging, restart & give-up confirmation
 * dialogs (Cancel and Confirm), chording, and the game-over result overlay.
 */
@RunWith(AndroidJUnit4::class)
class MinesweeperGameplayAndDialogsE2eTest {
    @After
    fun cleanUpPrefs() {
        clearPersistedState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun preStart_tapModeHintSwap_longPressRefused_firstTapInFlagModeOpensAndStartsClock() {
        val (device, _, packageName) = launchFresh(clearState = true)
        startFieldFromHome(device, SIZE_SMALL, DIFF_EASY)

        assertNotNull(
            "dig-mode pre-start hint missing",
            device.wait(Until.findObject(By.text(HINT_DIG_MODE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "clock did not start at 00:00",
            device.wait(Until.findObject(By.desc("Elapsed time: 00:00")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(80, coveredCount(device))

        // Long-press before the first dig cannot plant a flag because mines are not laid yet.
        val firstBefore = device.wait(Until.findObject(By.desc(FIRST_CELL_COVERED)), CONTENT_TIMEOUT_MS)!!
        firstBefore.longClick()
        assertNull(
            "long-press before first dig should not plant a flag",
            device.wait(Until.findObject(By.descContains(FLAGGED_SUFFIX)), SHORT_WAIT_MS),
        )
        assertEquals(80, coveredCount(device))
        assertNotNull(device.findObject(By.desc("8 mines remaining")))

        // Toggling to Flag mode updates the pre-start gesture hint.
        waitObject(device, By.text(FLAG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "flag-mode pre-start hint did not appear",
            waitObject(device, By.text(HINT_FLAG_MODE), EFFECT_TIMEOUT_MS),
        )

        // Switching back to Dig mode restores the original hint.
        waitObject(device, By.text(DIG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "dig-mode pre-start hint did not return",
            waitObject(device, By.text(HINT_DIG_MODE), EFFECT_TIMEOUT_MS),
        )

        // First tap ALWAYS opens safely even when Flag mode is selected.
        waitObject(device, By.text(FLAG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(waitObject(device, By.text(HINT_FLAG_MODE), EFFECT_TIMEOUT_MS))
        waitObject(device, By.desc(FIRST_CELL_COVERED), CONTENT_TIMEOUT_MS)!!.click()

        assertTrue(
            "opening tap in Flag mode did not open the board safely",
            pollUntil(EFFECT_TIMEOUT_MS) {
                coveredCount(device) < 80 &&
                    device.findObject(By.desc("Row 1, column 1$EMPTY_SUFFIX")) != null
            },
        )
        assertTrue(
            "pre-start hint did not disappear after first reveal",
            pollUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(HINT_FLAG_MODE)) == null &&
                    device.findObject(By.text(HINT_DIG_MODE)) == null
            },
        )
        // Clock advances past 00:00 once the field is started (unless the opening cascade won).
        if (!isResultOverlayVisible(device)) {
            assertTrue(
                "elapsed timer did not tick past 00:00 after first reveal",
                pollUntil(CLOCK_TICK_TIMEOUT_MS) {
                    val desc = elapsedTimeDescription(device)
                    desc != null && desc != "Elapsed time: 00:00"
                },
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun flagging_flagModeUnflag_digProtection_longPressToggle_andOverFlagCounter() {
        val (device, _, packageName) = launchFresh(clearState = true)
        startStartedSmallMediumField(device)

        // 1. Flag mode tap flags the cell and decrements mines remaining (12 -> 11).
        waitObject(device, By.text(FLAG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        clearCache()
        val targetCell =
            device
                .findObjects(By.descContains(COVERED_SUFFIX))
                .first { it.contentDescription?.endsWith(COVERED_SUFFIX) == true }
        val pos = targetCell.contentDescription!!.removeSuffix(COVERED_SUFFIX)
        targetCell.click()
        assertTrue(
            "Flag mode tap did not flag $pos",
            pollUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.desc(pos + FLAGGED_SUFFIX)) != null &&
                    device.findObject(By.desc("11 mines remaining")) != null
            },
        )

        // 2. Switching to Dig mode and tapping the flagged cell leaves it safely flagged.
        waitObject(device, By.text(DIG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        waitObject(device, By.desc(pos + FLAGGED_SUFFIX), EFFECT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Dig tap should not uncover or unflag $pos",
            pollUntil(SHORT_WAIT_MS) { device.findObject(By.desc(pos + FLAGGED_SUFFIX)) != null },
        )
        assertNotNull(waitObject(device, By.desc("11 mines remaining"), EFFECT_TIMEOUT_MS))

        // 3. Flag mode tap on the flagged cell unflags it (11 -> 12).
        waitObject(device, By.text(FLAG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        waitObject(device, By.desc(pos + FLAGGED_SUFFIX), EFFECT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Flag mode second tap did not unflag $pos",
            pollUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.desc(pos + COVERED_SUFFIX)) != null &&
                    device.findObject(By.desc("12 mines remaining")) != null
            },
        )

        // 4. In Dig mode, long-press flags and long-press again unflags.
        waitObject(device, By.text(DIG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        waitObject(device, By.desc(pos + COVERED_SUFFIX), EFFECT_TIMEOUT_MS)!!.longClick()
        assertTrue(
            "Dig-mode long-press did not flag $pos",
            pollUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.desc(pos + FLAGGED_SUFFIX)) != null &&
                    device.findObject(By.desc("11 mines remaining")) != null
            },
        )
        waitObject(device, By.desc(pos + FLAGGED_SUFFIX), EFFECT_TIMEOUT_MS)!!.longClick()
        assertTrue(
            "Dig-mode second long-press did not unflag $pos",
            pollUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.desc(pos + COVERED_SUFFIX)) != null &&
                    device.findObject(By.desc("12 mines remaining")) != null
            },
        )

        // 5. Over-flagging past the 12-mine total turns the counter negative ("Over-flagged by 1 mine", "-1").
        // Every non-over game has at least mineCount + 1 = 13 covered cells.
        waitObject(device, By.text(FLAG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        clearCache()
        val positionsToFlag =
            device
                .findObjects(By.descContains(COVERED_SUFFIX))
                .filter { it.contentDescription?.endsWith(COVERED_SUFFIX) == true }
                .take(SMALL_MEDIUM_MINES + 1)
                .map { it.contentDescription!!.removeSuffix(COVERED_SUFFIX) }
        assertEquals(
            "active Small/Medium board must have at least 13 covered cells",
            SMALL_MEDIUM_MINES + 1,
            positionsToFlag.size,
        )
        for (p in positionsToFlag) {
            waitObject(device, By.desc(p + COVERED_SUFFIX), EFFECT_TIMEOUT_MS)!!.click()
            assertTrue(
                "cell $p failed to flag during over-flag check",
                pollUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.desc(p + FLAGGED_SUFFIX)) != null },
            )
        }
        val overFlaggedCounter = waitObject(device, By.desc("Over-flagged by 1 mine"), EFFECT_TIMEOUT_MS)
        assertNotNull("over-flagged counter description did not appear", overFlaggedCounter)
        assertNotNull(
            "over-flagged counter '-1' text did not appear",
            waitObject(device, By.text("-1"), EFFECT_TIMEOUT_MS),
        )

        // Unflagging one cell returns counter to 0 mines remaining.
        val lastFlagged = positionsToFlag.last()
        waitObject(device, By.desc(lastFlagged + FLAGGED_SUFFIX), EFFECT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "counter did not return to 0 mines remaining",
            waitObject(device, By.desc("0 mines remaining"), EFFECT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun untouchedField_newFieldRestartsSilently_andGiveUpExitsWithoutDialogOrStats() {
        val (device, _, packageName) = launchFresh(clearState = true)
        startFieldFromHome(device, SIZE_SMALL, DIFF_EASY)

        // Untouched board restarts without confirmation dialog.
        device.wait(Until.findObject(By.text(NEW_FIELD_TITLE)), CONTENT_TIMEOUT_MS)!!.click()
        assertNull(
            "untouched board should not show restart confirmation dialog",
            device.wait(Until.findObject(By.text(CONFIRM_NEW_FIELD_TITLE)), SHORT_WAIT_MS),
        )
        assertEquals(80, coveredCount(device))
        assertNotNull(device.findObject(By.text(HINT_DIG_MODE)))

        // Untouched board gives up without confirmation dialog and records no played game.
        device.wait(Until.findObject(By.text(GIVE_UP_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertNull(
            "untouched board should not show give-up confirmation dialog",
            device.wait(Until.findObject(By.text(CONFIRM_GIVE_UP_TITLE)), SHORT_WAIT_MS),
        )
        assertNotNull(
            "untouched Give Up did not return to Home",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "Continue should not appear after giving up untouched field",
            device.findObject(By.text(CONTINUE_BUTTON)),
        )
        assertNotNull(
            "untouched Give Up should not increment Small played stats",
            device.wait(Until.findObject(By.desc("Small, 0 of 0 cleared")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun inProgress_newFieldDialog_cancelPreservesBoard_confirmResetsToFreshField() {
        val (device, _, packageName) = launchFresh(clearState = true)
        startStartedSmallMediumField(device)

        // Flag one cell in Flag mode so we can verify both Cancel preservation and Confirm Dig-mode reset.
        waitObject(device, By.text(FLAG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        clearCache()
        val target =
            device
                .findObjects(By.descContains(COVERED_SUFFIX))
                .first { it.contentDescription?.endsWith(COVERED_SUFFIX) == true }
        val flaggedPos = target.contentDescription!!.removeSuffix(COVERED_SUFFIX)
        target.click()
        assertTrue(
            "cell $flaggedPos was not flagged",
            pollUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.desc(flaggedPos + FLAGGED_SUFFIX)) != null },
        )
        val coveredBefore = coveredCount(device)

        // 1. Tap New Field -> confirmation dialog appears -> Cancel keeps exact board state.
        device.wait(Until.findObject(By.text(NEW_FIELD_TITLE)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "restart confirmation title missing",
            device.wait(Until.findObject(By.text(CONFIRM_NEW_FIELD_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "restart confirmation message missing",
            device.wait(Until.findObject(By.text(CONFIRM_NEW_FIELD_MESSAGE)), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, CONFIRM_NEW_FIELD_TITLE, CANCEL_BUTTON)

        assertTrue(
            "restart dialog did not dismiss on Cancel",
            pollUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.text(CONFIRM_NEW_FIELD_TITLE)) == null },
        )
        assertNotNull(
            "flagged cell $flaggedPos lost after cancelling restart",
            device.findObject(By.desc(flaggedPos + FLAGGED_SUFFIX)),
        )
        assertNotNull(device.findObject(By.desc("11 mines remaining")))
        assertEquals(coveredBefore, coveredCount(device))

        // 2. Tap New Field again -> Confirm resets to fresh untouched field in Dig mode.
        device.wait(Until.findObject(By.text(NEW_FIELD_TITLE)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "restart confirmation title missing on second tap",
            device.wait(Until.findObject(By.text(CONFIRM_NEW_FIELD_TITLE)), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, CONFIRM_NEW_FIELD_TITLE, NEW_FIELD_TITLE)

        assertTrue(
            "confirming New Field did not reset all 80 cells to Covered",
            pollUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(CONFIRM_NEW_FIELD_TITLE)) == null &&
                    coveredCount(device) == 80
            },
        )
        assertNotNull(
            "mine counter did not reset to 12 mines remaining",
            device.wait(Until.findObject(By.desc("12 mines remaining")), EFFECT_TIMEOUT_MS),
        )
        assertNotNull(
            "tap mode did not reset to Dig (pre-start dig hint missing)",
            device.wait(Until.findObject(By.text(HINT_DIG_MODE)), EFFECT_TIMEOUT_MS),
        )
        assertNotNull(
            "clock did not reset to 00:00",
            device.wait(Until.findObject(By.desc("Elapsed time: 00:00")), EFFECT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun inProgress_giveUpDialog_cancelPreservesBoard_confirmAbandonsAndRecordsLoss() {
        val (device, targetContext, packageName) = launchFresh(clearState = true)
        startStartedSmallMediumField(device)

        waitObject(device, By.text(FLAG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        clearCache()
        val target =
            device
                .findObjects(By.descContains(COVERED_SUFFIX))
                .first { it.contentDescription?.endsWith(COVERED_SUFFIX) == true }
        val flaggedPos = target.contentDescription!!.removeSuffix(COVERED_SUFFIX)
        target.click()
        assertTrue(
            "cell $flaggedPos was not flagged",
            pollUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.desc(flaggedPos + FLAGGED_SUFFIX)) != null },
        )
        val coveredBefore = coveredCount(device)

        // 1. Tap Give Up -> confirmation dialog appears -> Cancel keeps exact board state.
        device.wait(Until.findObject(By.text(GIVE_UP_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "give-up confirmation title missing",
            device.wait(Until.findObject(By.text(CONFIRM_GIVE_UP_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "give-up confirmation message missing",
            device.wait(Until.findObject(By.text(CONFIRM_GIVE_UP_MESSAGE)), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, CONFIRM_GIVE_UP_TITLE, CANCEL_BUTTON)

        assertTrue(
            "give-up dialog did not dismiss on Cancel",
            pollUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.text(CONFIRM_GIVE_UP_TITLE)) == null },
        )
        assertNotNull(
            "flagged cell $flaggedPos lost after cancelling give-up",
            device.findObject(By.desc(flaggedPos + FLAGGED_SUFFIX)),
        )
        assertEquals(coveredBefore, coveredCount(device))

        // 2. Tap Give Up again -> Confirm exits to Home, hides Continue, clears saved game, records loss.
        device.wait(Until.findObject(By.text(GIVE_UP_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "give-up confirmation title missing on second tap",
            device.wait(Until.findObject(By.text(CONFIRM_GIVE_UP_TITLE)), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, CONFIRM_GIVE_UP_TITLE, GIVE_UP_BUTTON)

        assertNotNull(
            "confirming Give Up did not return to Home",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "Continue must not appear after giving up the active game",
            device.wait(Until.findObject(By.text(CONTINUE_BUTTON)), SHORT_WAIT_MS),
        )
        assertNotNull(
            "Small stats did not record 0 of 1 cleared after Give Up",
            device.wait(Until.findObject(By.desc("Small, 0 of 1 cleared")), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "InProgressField slot was not cleared after Give Up",
            pollUntil(EFFECT_TIMEOUT_MS) {
                InProgressField(targetContext).load(GameConfig(BoardSize.SMALL, Difficulty.MEDIUM)) == null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun chord_protectedInFlagMode_andOpensNeighboursInDigMode() {
        val (device, _, packageName) = launchFresh(clearState = true)
        startStartedSmallMediumField(device)

        val candidate = findChordableNumberCell(device)
        assertNotNull("no frontier numbered cell with excess covered neighbours found", candidate)
        val (numberCell, coveredNeighbours) = candidate!!
        val count = numberCell.adjacentMines!!

        // Switch to Flag mode and place exactly `count` flags on neighbours of numberCell.
        device.wait(Until.findObject(By.text(FLAG_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        for (neighbour in coveredNeighbours.take(count)) {
            cellByPosition(device, neighbour.row, neighbour.col)!!.click()
            assertTrue(
                "neighbour ${neighbour.positionPrefix} did not become Flagged",
                pollUntil(EFFECT_TIMEOUT_MS) {
                    device.findObject(By.desc("${neighbour.positionPrefix}$FLAGGED_SUFFIX")) != null
                },
            )
        }

        // Tapping the satisfied numbered cell in Flag mode must NOT chord or open anything.
        val coveredBeforeFlagTap = coveredCount(device)
        cellByPosition(device, numberCell.row, numberCell.col)!!.click()
        assertFalse(
            "tapping a satisfied number in Flag mode must not end the game",
            pollUntil(SHORT_WAIT_MS) { isResultOverlayVisible(device) },
        )
        assertEquals(
            "tapping a satisfied number in Flag mode must not open neighbours",
            coveredBeforeFlagTap,
            coveredCount(device),
        )

        // Switching to Dig mode and tapping the SAME satisfied numbered cell MUST execute the chord.
        device.wait(Until.findObject(By.text(DIG_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        cellByPosition(device, numberCell.row, numberCell.col)!!.click()
        assertTrue(
            "chording in Dig mode neither opened neighbours nor triggered game-over",
            pollUntil(EFFECT_TIMEOUT_MS) {
                isResultOverlayVisible(device) || coveredCount(device) < coveredBeforeFlagTap
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun gameOverLoss_overlayViewBoardShowResultPlayAgain_andBackToHome() {
        val (device, _, packageName) = launchFresh(clearState = true)
        startFieldFromHome(device, SIZE_SMALL, DIFF_EXPERT)

        // Round 1: dig until hitting a mine on dense Small/Expert (18 mines in 80 cells).
        playUntilBoom(device)

        assertNotNull("Boom! title missing on loss overlay", device.findObject(By.text(BOOM_TITLE)))
        assertNull("loss overlay must not show winning Time label", device.findObject(By.text(GAME_TIME_LABEL)))
        assertNotNull("Play Again button missing on loss overlay", device.findObject(By.text(PLAY_AGAIN_BUTTON)))
        assertNotNull("View Board button missing on loss overlay", device.findObject(By.text(VIEW_BOARD_BUTTON)))
        assertNotNull("Back button missing on loss overlay", device.findObject(By.text(BACK_BUTTON)))

        // View Board hides the result card and displays the bottom bar with Show Result & Play Again.
        device.findObject(By.text(VIEW_BOARD_BUTTON))!!.click()
        assertNotNull(
            "Show Result button did not appear after tapping View Board",
            device.wait(Until.findObject(By.text(SHOW_RESULT_BUTTON)), EFFECT_TIMEOUT_MS),
        )
        assertNotNull(
            "Play Again button missing in View Board bar",
            device.wait(Until.findObject(By.text(PLAY_AGAIN_BUTTON)), EFFECT_TIMEOUT_MS),
        )
        assertTrue(
            "Boom! card should hide while viewing the finished board",
            pollUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.text(BOOM_TITLE)) == null },
        )

        // Show Result restores the Boom! result card.
        device.findObject(By.text(SHOW_RESULT_BUTTON))!!.click()
        assertNotNull(
            "Boom! card did not return after tapping Show Result",
            device.wait(Until.findObject(By.text(BOOM_TITLE)), EFFECT_TIMEOUT_MS),
        )

        // Play Again deals a fresh untouched Small/Expert board.
        device.findObject(By.text(PLAY_AGAIN_BUTTON))!!.click()
        assertTrue(
            "Play Again did not deal a fresh 80-cell covered board",
            pollUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(BOOM_TITLE)) == null &&
                    coveredCount(device) == 80
            },
        )
        assertNotNull(
            "fresh board after Play Again missing 18 mines remaining",
            device.wait(Until.findObject(By.desc("18 mines remaining")), EFFECT_TIMEOUT_MS),
        )
        assertNotNull(
            "fresh board after Play Again missing dig pre-start hint",
            device.wait(Until.findObject(By.text(HINT_DIG_MODE)), EFFECT_TIMEOUT_MS),
        )

        // Round 2: hit a mine again and tap Back -> returns to Home with no Continue and 0 of 2 cleared.
        playUntilBoom(device)
        device.wait(Until.findObject(By.text(BACK_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Back on loss overlay did not return to Home",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "Continue should not appear after losing a game",
            device.wait(Until.findObject(By.text(CONTINUE_BUTTON)), SHORT_WAIT_MS),
        )
        assertNotNull(
            "Small stats did not record 0 of 2 cleared after two losses",
            device.wait(Until.findObject(By.desc("Small, 0 of 2 cleared")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    /**
     * Starts a Small/Medium (12 mines, 80 cells) field and performs the guaranteed-safe
     * opening tap at Row 1, column 1, ensuring the field is live and started.
     */
    private fun startStartedSmallMediumField(device: UiDevice) {
        startFieldFromHome(device, SIZE_SMALL, DIFF_MEDIUM)
        repeat(MAX_START_ATTEMPTS) {
            device.wait(Until.findObject(By.desc(FIRST_CELL_COVERED)), CONTENT_TIMEOUT_MS)!!.click()
            assertTrue(
                "opening tap did not open any cells",
                pollUntil(EFFECT_TIMEOUT_MS) { coveredCount(device) < 80 || isResultOverlayVisible(device) },
            )
            if (!isResultOverlayVisible(device)) return
            device.wait(Until.findObject(By.text(PLAY_AGAIN_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
            assertNotNull(device.wait(Until.findObject(By.desc(FIRST_CELL_COVERED)), CONTENT_TIMEOUT_MS))
        }
        throw AssertionError("could not obtain an active non-finished Small/Medium field")
    }

    /**
     * Finds a revealed numbered cell whose count `k` is strictly smaller than its number of
     * covered neighbours, so flagging `k` neighbours and chording is guaranteed to open at
     * least one remaining covered neighbour.
     */
    private fun findChordableNumberCell(
        device: UiDevice,
    ): Pair<MinesweeperE2eHarness.ParsedCell, List<MinesweeperE2eHarness.ParsedCell>>? {
        repeat(MAX_START_ATTEMPTS) { attempt ->
            if (attempt > 0) {
                device.wait(Until.findObject(By.text(NEW_FIELD_TITLE)), CONTENT_TIMEOUT_MS)!!.click()
                if (device.wait(Until.findObject(By.text(CONFIRM_NEW_FIELD_TITLE)), SHORT_WAIT_MS) != null) {
                    clickDialogButton(device, CONFIRM_NEW_FIELD_TITLE, NEW_FIELD_TITLE)
                }
                device.wait(Until.findObject(By.desc(FIRST_CELL_COVERED)), CONTENT_TIMEOUT_MS)!!.click()
                pollUntil(EFFECT_TIMEOUT_MS) { coveredCount(device) < 80 }
            }
            val cells = parseCells(device)
            val byPos = cells.associateBy { it.row to it.col }
            val candidates =
                cells.filter { cell ->
                    val count = cell.adjacentMines
                    count != null && count in 1..3
                }
            for (cell in candidates) {
                val count = cell.adjacentMines!!
                val coveredNeighbours =
                    NEIGHBOUR_OFFSETS.mapNotNull { (dr, dc) ->
                        byPos[(cell.row + dr) to (cell.col + dc)]?.takeIf { it.isCovered }
                    }
                if (coveredNeighbours.size >= count + 1) {
                    return cell to coveredNeighbours
                }
            }
        }
        return null
    }

    /**
     * Opens Row 1, column 1 (always safe) and then digs covered cells on a dense Small/Expert
     * board (18 mines in 80 cells) until a mine detonates and the Boom! overlay appears.
     */
    private fun playUntilBoom(device: UiDevice) {
        device.wait(Until.findObject(By.desc(FIRST_CELL_COVERED)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "opening tap on Small/Expert did not open cells",
            pollUntil(EFFECT_TIMEOUT_MS) { coveredCount(device) < 80 },
        )

        repeat(MAX_DIGS_TO_MINE) {
            if (device.findObject(By.text(BOOM_TITLE)) != null) return
            val covered = device.findObjects(By.descContains(COVERED_SUFFIX))
            if (covered.isEmpty()) return@repeat
            val before = covered.size
            covered.first().click()
            pollUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(BOOM_TITLE)) != null ||
                    coveredCount(device) < before
            }
        }
        assertNotNull(
            "expected Boom! overlay after digging covered cells on Small/Expert",
            device.wait(Until.findObject(By.text(BOOM_TITLE)), EFFECT_TIMEOUT_MS),
        )
    }

    private companion object {
        private const val SMALL_MEDIUM_MINES = 12
        private const val CLOCK_TICK_TIMEOUT_MS = 5_000L
        private const val MAX_START_ATTEMPTS = 3
        private const val MAX_DIGS_TO_MINE = 64
        private val NEIGHBOUR_OFFSETS =
            listOf(
                -1 to -1,
                -1 to 0,
                -1 to 1,
                0 to -1,
                0 to 1,
                1 to -1,
                1 to 0,
                1 to 1,
            )
    }
}
