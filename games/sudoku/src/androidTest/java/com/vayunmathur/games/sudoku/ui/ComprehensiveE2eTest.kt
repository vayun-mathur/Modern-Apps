package com.vayunmathur.games.sudoku.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.sudoku.data.BoardSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive offline E2E coverage across every user action and state in `:games:sudoku`:
 * board-size & difficulty selection, cell selection & given immutability, digit entry & remaining
 * badges, re-tap erase & Erase button, multi-step Undo stack, Notes/pencil toggling & peer note
 * auto-clearing, conflict & live Highlight-mistakes setting, Hint prioritization, Answer mode (3
 * lives, rejection, Out of lives overlay, View Board/Show Result, Try Again restart, persistence),
 * Pause/Resume (clock ticking, Give Up Cancel & Confirm dialogs, Back + Continue, home-button
 * lifecycle resume), Win journey (Congratulations overlay, View Board, Play Again, statistics
 * updates), and Game Center achievements navigation.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Test
    fun boardSizesAndDifficulties_allRemainingOptionsReflectedInBoardTitle() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        val configs =
            listOf(
                Triple(SudokuE2eHarness.SIZE_SIX_LABEL, SudokuE2eHarness.DIFFICULTY_HARD_LABEL, "6x6 · Hard"),
                Triple(SudokuE2eHarness.SIZE_NINE_LABEL, SudokuE2eHarness.DIFFICULTY_EASY_LABEL, "9x9 · Easy"),
                Triple(SudokuE2eHarness.SIZE_NINE_LABEL, SudokuE2eHarness.DIFFICULTY_HARD_LABEL, "9x9 · Hard"),
            )
        for ((sizeLabel, difficultyLabel, expectedTitle) in configs) {
            SudokuE2eHarness.startNewGame(device, sizeLabel, difficultyLabel)
            assertNotNull(
                "board title '$expectedTitle' never appeared",
                device.wait(Until.findObject(By.text(expectedTitle)), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
            )
            val back =
                device.wait(
                    Until.findObject(By.pkg(env.packageName).desc(SudokuE2eHarness.BACK_LABEL)),
                    SudokuE2eHarness.CONTENT_TIMEOUT_MS,
                )
            assertNotNull("top bar back button missing on $expectedTitle", back)
            back!!.click()
            assertNotNull(
                "did not return to home from $expectedTitle",
                device.wait(
                    Until.findObject(By.text(SudokuE2eHarness.NEW_GAME_BUTTON)),
                    SudokuE2eHarness.CONTENT_TIMEOUT_MS,
                ),
            )
        }
        assertEquals(env.packageName, device.currentPackageName)
    }

    @Test
    fun cellSelection_givenImmutable_enterRetapEraseAndFullUndoStack() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        SudokuE2eHarness.startNewGame(
            device,
            SudokuE2eHarness.SIZE_SIX_LABEL,
            SudokuE2eHarness.DIFFICULTY_EASY_LABEL,
        )

        // Undo starts disabled before any move.
        val undoInitial =
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.UNDO_BUTTON)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("undo button missing", undoInitial)
        assertFalse(
            "undo should be disabled before the first move",
            SudokuE2eHarness.isControlEnabled(undoInitial!!),
        )

        // Given cells can be selected but never overwritten or erased.
        val cells = SudokuE2eHarness.parseCells(device)
        val givenCell =
            cells.firstOrNull {
                !it.isEmpty &&
                    SudokuE2eHarness
                        .stateOf(env.instrumentation, it.positionPrefix)
                        ?.contains(SudokuE2eHarness.GIVEN_STATE) == true
            }
        assertNotNull("no given cell found on 6x6 board", givenCell)
        device.findObject(By.desc(givenCell!!.desc))!!.click()
        assertTrue(
            "tapping given cell ${givenCell.positionPrefix} did not mark it selected",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.isSelectedByDescPrefix(env.instrumentation, givenCell.positionPrefix)
            },
        )
        val otherDigit = if (givenCell.value == "1") "2" else "1"
        device.findObject(By.desc("Enter $otherDigit"))!!.click()
        device.findObject(By.text(SudokuE2eHarness.ERASE_BUTTON))!!.click()
        assertNotNull(
            "given cell ${givenCell.desc} was mutated by input or erase",
            device.findObject(By.desc(givenCell.desc)),
        )
        assertFalse(
            "mutating a given cell should not enable undo",
            SudokuE2eHarness.isControlEnabled(device.findObject(By.text(SudokuE2eHarness.UNDO_BUTTON))!!),
        )

        // Pick a digit with remaining > 0 so we also prove the number-pad remaining badge updates.
        val digitWithRemaining =
            (1..6).map(Int::toString).firstOrNull { symbol ->
                (SudokuE2eHarness.remainingCountForDigit(env.instrumentation, symbol) ?: 0) > 0
            }
        assertNotNull("no digit on 6x6 board had remaining count > 0", digitWithRemaining)
        val remainingBefore = SudokuE2eHarness.remainingCountForDigit(env.instrumentation, digitWithRemaining!!)!!
        val altDigit = if (digitWithRemaining == "1") "2" else "1"

        val emptyCell = cells.first { it.isEmpty }
        val pos = emptyCell.positionPrefix
        device.findObject(By.desc(emptyCell.desc))!!.click()
        assertTrue(
            "tapping empty cell $pos did not mark it selected",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.isSelectedByDescPrefix(env.instrumentation, pos)
            },
        )

        // Move 1: enter digitWithRemaining -> value updates, remaining count decrements, Undo enables.
        device.findObject(By.desc("Enter $digitWithRemaining"))!!.click()
        assertTrue(
            "cell $pos did not update to $digitWithRemaining",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("$pos, $digitWithRemaining")) != null
            },
        )
        assertTrue(
            "remaining badge for $digitWithRemaining did not decrement from $remainingBefore",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.remainingCountForDigit(env.instrumentation, digitWithRemaining) ==
                    remainingBefore - 1
            },
        )
        assertTrue(
            "undo stayed disabled after entering a digit",
            SudokuE2eHarness.isControlEnabled(device.findObject(By.text(SudokuE2eHarness.UNDO_BUTTON))!!),
        )

        // Move 2: re-tapping the same digit erases the cell and restores remaining count.
        device.findObject(By.desc("Enter $digitWithRemaining"))!!.click()
        assertTrue(
            "re-tapping $digitWithRemaining did not clear cell $pos",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(emptyCell.desc)) != null
            },
        )
        assertTrue(
            "remaining badge did not return to $remainingBefore after re-tap erase",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.remainingCountForDigit(env.instrumentation, digitWithRemaining) == remainingBefore
            },
        )

        // Move 3 + 4: enter altDigit, then clear via Erase action button.
        device.findObject(By.desc("Enter $altDigit"))!!.click()
        assertTrue(
            "cell $pos did not update to $altDigit",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("$pos, $altDigit")) != null
            },
        )
        device.findObject(By.text(SudokuE2eHarness.ERASE_BUTTON))!!.click()
        assertTrue(
            "Erase button did not clear $altDigit from $pos",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(emptyCell.desc)) != null
            },
        )

        // Unwind all 4 moves via Undo and confirm Undo disables again once history empties.
        device.findObject(By.text(SudokuE2eHarness.UNDO_BUTTON))!!.click()
        assertTrue(
            "undo #1 did not restore $altDigit",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("$pos, $altDigit")) != null
            },
        )
        device.findObject(By.text(SudokuE2eHarness.UNDO_BUTTON))!!.click()
        assertTrue(
            "undo #2 did not restore empty before $altDigit",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(emptyCell.desc)) != null
            },
        )
        device.findObject(By.text(SudokuE2eHarness.UNDO_BUTTON))!!.click()
        assertTrue(
            "undo #3 did not restore $digitWithRemaining before re-tap erase",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("$pos, $digitWithRemaining")) != null
            },
        )
        device.findObject(By.text(SudokuE2eHarness.UNDO_BUTTON))!!.click()
        assertTrue(
            "undo #4 did not restore empty initial state",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(emptyCell.desc)) != null
            },
        )
        assertTrue(
            "undo button did not disable after emptying undo stack",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                device
                    .findObject(By.text(SudokuE2eHarness.UNDO_BUTTON))
                    ?.let(SudokuE2eHarness::isControlEnabled) == false
            },
        )
        assertEquals(env.packageName, device.currentPackageName)
    }

    @Test
    fun notesMode_toggleMultiMarkRemove_eraseNotes_andPeerAutoClear() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        SudokuE2eHarness.startNewGame(
            device,
            SudokuE2eHarness.SIZE_SIX_LABEL,
            SudokuE2eHarness.DIFFICULTY_EASY_LABEL,
        )

        val pair = SudokuE2eHarness.findTwoEmptyPeers(device, BoardSize.SIX)
        assertNotNull("no pair of empty peer cells found on 6x6 Easy board", pair)
        val (cellA, cellB) = pair!!

        assertEquals(
            false,
            SudokuE2eHarness.isCheckedByTextContains(env.instrumentation, SudokuE2eHarness.NOTES_BUTTON),
        )
        device.findObject(By.text(SudokuE2eHarness.NOTES_BUTTON))!!.click()
        assertTrue(
            "Notes toggle did not switch to checked",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.isCheckedByTextContains(env.instrumentation, SudokuE2eHarness.NOTES_BUTTON) == true
            },
        )
        assertNotNull(
            "Note 1 key did not appear in notes mode",
            device.wait(Until.findObject(By.desc("Note 1")), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "notes-mode key should not carry a remaining-count state description",
            SudokuE2eHarness.stateOf(env.instrumentation, "Note 1"),
        )

        // Add marks 1 and 2 to cellA, toggle mark 1 off, then Erase the remaining mark 2.
        device.findObject(By.desc(cellA.desc))!!.click()
        device.findObject(By.desc("Note 1"))!!.click()
        device.findObject(By.desc("Note 2"))!!.click()
        assertTrue(
            "cellA did not show notes '1 2'",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                SudokuE2eHarness
                    .stateOf(env.instrumentation, cellA.positionPrefix)
                    ?.contains("${SudokuE2eHarness.NOTES_STATE} 1 2") == true
            },
        )
        device.findObject(By.desc("Note 1"))!!.click()
        assertTrue(
            "toggling Note 1 off did not leave 'notes 2'",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                SudokuE2eHarness.stateOf(env.instrumentation, cellA.positionPrefix) ==
                    "${SudokuE2eHarness.NOTES_STATE} 2"
            },
        )
        device.findObject(By.text(SudokuE2eHarness.ERASE_BUTTON))!!.click()
        var stateAfterErase: String? = null
        assertTrue(
            "Erase did not clear pencil marks from cellA (state='$stateAfterErase')",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                stateAfterErase = SudokuE2eHarness.stateOf(env.instrumentation, cellA.positionPrefix)
                stateAfterErase == null || !stateAfterErase!!.contains(SudokuE2eHarness.NOTES_STATE)
            },
        )

        // Re-add Note 4 to cellA, switch Notes OFF, and place 4 in peer cellB -> auto-clears cellA's note.
        device.findObject(By.desc("Note 4"))!!.click()
        assertTrue(
            "cellA did not record note 4",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                SudokuE2eHarness.stateOf(env.instrumentation, cellA.positionPrefix) ==
                    "${SudokuE2eHarness.NOTES_STATE} 4"
            },
        )
        device.findObject(By.text(SudokuE2eHarness.NOTES_BUTTON))!!.click()
        assertTrue(
            "Notes toggle did not switch back off",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.isCheckedByTextContains(env.instrumentation, SudokuE2eHarness.NOTES_BUTTON) == false &&
                    device.findObject(By.desc("Enter 4")) != null
            },
        )
        device.findObject(By.desc(cellB.desc))!!.click()
        device.findObject(By.desc("Enter 4"))!!.click()
        assertTrue(
            "placing 4 in peer cellB did not auto-clear note 4 from cellA",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                val cellAState = SudokuE2eHarness.stateOf(env.instrumentation, cellA.positionPrefix)
                device.findObject(By.desc("${cellB.positionPrefix}, 4")) != null &&
                    (cellAState == null || !cellAState.contains(SudokuE2eHarness.NOTES_STATE))
            },
        )
        assertEquals(env.packageName, device.currentPackageName)
    }

    @Test
    fun conflictDetection_highlightMistakesLiveToggle_andHintFixesWrongCellFirst() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        assertEquals(
            true,
            SudokuE2eHarness.isCheckedByTextContains(env.instrumentation, SudokuE2eHarness.HIGHLIGHT_MISTAKES_LABEL),
        )
        SudokuE2eHarness.startNewGame(
            device,
            SudokuE2eHarness.SIZE_SIX_LABEL,
            SudokuE2eHarness.DIFFICULTY_EASY_LABEL,
        )

        val peerPair = SudokuE2eHarness.findConflictingPeerPair(env, BoardSize.SIX)
        assertNotNull("no given/empty peer pair found on 6x6 board", peerPair)
        val (givenPeer, emptyCell) = peerPair!!
        val wrongDigit = givenPeer.value
        val pos = emptyCell.positionPrefix

        // Entering a peer given's digit is guaranteed both a conflict and wrong vs solution.
        device.findObject(By.desc(emptyCell.desc))!!.click()
        device.findObject(By.desc("Enter $wrongDigit"))!!.click()
        assertTrue(
            "wrong duplicate entry at $pos did not expose both incorrect and conflict states",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                val state = SudokuE2eHarness.stateOf(env.instrumentation, pos) ?: return@pollUntil false
                state.contains(SudokuE2eHarness.INCORRECT_STATE) && state.contains(SudokuE2eHarness.CONFLICT_STATE)
            },
        )

        // Go home, turn Highlight mistakes OFF, and Continue -> incorrect hides, conflict remains.
        device.findObject(By.pkg(env.packageName).desc(SudokuE2eHarness.BACK_LABEL))!!.click()
        val highlightRow =
            device.wait(
                Until.findObject(By.textContains(SudokuE2eHarness.HIGHLIGHT_MISTAKES_LABEL)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Highlight mistakes setting row missing on home", highlightRow)
        highlightRow!!.click()
        assertTrue(
            "Highlight mistakes switch did not flip off",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.isCheckedByTextContains(
                    env.instrumentation,
                    SudokuE2eHarness.HIGHLIGHT_MISTAKES_LABEL,
                ) == false
            },
        )

        val continueBtn =
            SudokuE2eHarness.waitOrScrollUpFor(device, By.text(SudokuE2eHarness.CONTINUE_BUTTON))
        assertNotNull("Continue button missing while game is in progress", continueBtn)
        continueBtn!!.click()
        assertTrue(
            "with Highlight mistakes off, $pos should still report conflict but not incorrect",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                val state = SudokuE2eHarness.stateOf(env.instrumentation, pos) ?: return@pollUntil false
                !state.contains(SudokuE2eHarness.INCORRECT_STATE) && state.contains(SudokuE2eHarness.CONFLICT_STATE)
            },
        )

        // Hint fixes the wrong cell first regardless of highlightMistakes or current selection.
        device.findObject(By.text(SudokuE2eHarness.HINT_BUTTON))!!.click()
        assertTrue(
            "Hint did not fix the wrong cell $pos and increment Hints: 1",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                val hintsShown = device.findObject(By.text("${SudokuE2eHarness.HINTS_PREFIX}1")) != null
                val fixedNode = device.findObject(By.descStartsWith("$pos, "))
                val fixedDesc = fixedNode?.contentDescription
                val state = SudokuE2eHarness.stateOf(env.instrumentation, pos)
                hintsShown &&
                    fixedDesc != null &&
                    fixedDesc != "$pos, $wrongDigit" &&
                    !fixedDesc.endsWith(SudokuE2eHarness.EMPTY_SUFFIX) &&
                    state == SudokuE2eHarness.ENTERED_STATE
            },
        )
        assertEquals(env.packageName, device.currentPackageName)
    }

    @Test
    fun answerMode_rejectsWrongDigits_livesDecrement_gameOverOverlay_viewBoard_andTryAgain() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        assertEquals(
            false,
            SudokuE2eHarness.isCheckedByTextContains(env.instrumentation, SudokuE2eHarness.ANSWER_MODE_LABEL),
        )
        val answerModeRow =
            device.wait(
                Until.findObject(By.textContains(SudokuE2eHarness.ANSWER_MODE_LABEL)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Answer mode setting row missing on home", answerModeRow)
        answerModeRow!!.click()
        assertTrue(
            "Answer mode switch did not turn on",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.isCheckedByTextContains(
                    env.instrumentation,
                    SudokuE2eHarness.ANSWER_MODE_LABEL,
                ) == true
            },
        )

        SudokuE2eHarness.startNewGame(
            device,
            SudokuE2eHarness.SIZE_SIX_LABEL,
            SudokuE2eHarness.DIFFICULTY_EASY_LABEL,
        )
        assertNotNull(
            "HeartsRow did not start with 3 hearts left in answer mode",
            device.wait(Until.findObject(By.desc("3 hearts left")), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )

        val peerPair = SudokuE2eHarness.findConflictingPeerPair(env, BoardSize.SIX, requireEnabledKey = true)
        assertNotNull("no enabled conflicting peer pair found in answer mode", peerPair)
        val (givenPeer, emptyCell) = peerPair!!
        val wrongKeyDesc = "Enter ${givenPeer.value}"
        device.findObject(By.desc(emptyCell.desc))!!.click()

        // Rejection 1 -> cell stays empty, 2 hearts left.
        device.findObject(By.desc(wrongKeyDesc))!!.click()
        assertTrue(
            "first wrong digit did not decrement hearts to 2",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("2 hearts left")) != null &&
                    device.findObject(By.desc(emptyCell.desc)) != null
            },
        )

        // Rejection 2 -> cell stays empty, 1 heart left.
        device.findObject(By.desc(wrongKeyDesc))!!.click()
        assertTrue(
            "second wrong digit did not decrement hearts to 1",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("1 heart left")) != null &&
                    device.findObject(By.desc(emptyCell.desc)) != null
            },
        )

        // Rejection 3 -> Out of lives overlay appears.
        device.findObject(By.desc(wrongKeyDesc))!!.click()
        assertNotNull(
            "Out of lives overlay never appeared after 3 rejections",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.OUT_OF_LIVES_TITLE)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Out of lives explanation message missing",
            device.findObject(By.text(SudokuE2eHarness.OUT_OF_LIVES_MESSAGE)),
        )

        // View Board hides card into bottom bar with Show Result; Show Result restores the card.
        device.findObject(By.text(SudokuE2eHarness.VIEW_BOARD_BUTTON))!!.click()
        assertNotNull(
            "Show Result button never appeared after tapping View Board",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.SHOW_RESULT_BUTTON)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        device.findObject(By.text(SudokuE2eHarness.SHOW_RESULT_BUTTON))!!.click()
        assertNotNull(
            "Out of lives card did not return after tapping Show Result",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.OUT_OF_LIVES_TITLE)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Try Again restarts the same puzzle with 3 fresh lives and no overlay.
        device.findObject(By.text(SudokuE2eHarness.TRY_AGAIN_BUTTON))!!.click()
        assertTrue(
            "Try Again did not restore 3 hearts left and dismiss overlay",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(SudokuE2eHarness.OUT_OF_LIVES_TITLE)) == null &&
                    device.findObject(By.desc("3 hearts left")) != null
            },
        )
        assertNotNull(
            "Try Again did not keep the same puzzle givens",
            device.findObject(By.desc(givenPeer.desc)),
        )

        // Verify Answer mode preference persists across a clean activity relaunch.
        SudokuE2eHarness.relaunchCleanTaskPreservingData(env)
        assertTrue(
            "Answer mode setting did not persist across relaunch",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.isCheckedByTextContains(
                    env.instrumentation,
                    SudokuE2eHarness.ANSWER_MODE_LABEL,
                ) == true
            },
        )
        assertEquals(env.packageName, device.currentPackageName)
    }

    @Test
    fun pauseResume_clockTicks_continuePreservesBoard_lifecycleResume_andGiveUpDialogCancelConfirm() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        SudokuE2eHarness.startNewGame(
            device,
            SudokuE2eHarness.SIZE_SIX_LABEL,
            SudokuE2eHarness.DIFFICULTY_EASY_LABEL,
        )

        // Verify the game clock ticks while resumed.
        val initialClock =
            device
                .wait(
                    Until.findObject(By.descStartsWith(SudokuE2eHarness.TIME_PREFIX)),
                    SudokuE2eHarness.CONTENT_TIMEOUT_MS,
                )?.contentDescription
        assertNotNull("clock text never appeared on board", initialClock)
        assertTrue(
            "game clock never ticked past $initialClock",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                val now = device.findObject(By.descStartsWith(SudokuE2eHarness.TIME_PREFIX))?.contentDescription
                now != null && now != initialClock
            },
        )

        // Enter a digit so we can verify preservation across Cancel, Back+Continue, and lifecycle resume.
        val emptyCell = SudokuE2eHarness.parseCells(device).first { it.isEmpty }
        val expectedDesc = "${emptyCell.positionPrefix}, 3"
        device.findObject(By.desc(emptyCell.desc))!!.click()
        device.findObject(By.desc("Enter 3"))!!.click()
        assertTrue(
            "digit 3 did not land in ${emptyCell.positionPrefix}",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(expectedDesc)) != null
            },
        )

        // Give Up dialog -> Cancel stays on the board with progress preserved.
        val giveUp = SudokuE2eHarness.waitOrScrollFor(device, By.text(SudokuE2eHarness.GIVE_UP_BUTTON))
        assertNotNull("Give Up button missing", giveUp)
        giveUp!!.click()
        assertNotNull(
            "Give Up confirmation dialog title never appeared",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.GIVE_UP_DIALOG_TITLE)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Give Up confirmation dialog message never appeared",
            device.findObject(By.text(SudokuE2eHarness.GIVE_UP_DIALOG_MESSAGE)),
        )
        SudokuE2eHarness.clickDialogButton(
            device = device,
            dialogTitle = SudokuE2eHarness.GIVE_UP_DIALOG_TITLE,
            buttonText = SudokuE2eHarness.CANCEL_BUTTON,
        )
        assertTrue(
            "Cancel did not dismiss Give Up dialog or lost board entry",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(SudokuE2eHarness.GIVE_UP_DIALOG_TITLE)) == null &&
                    device.findObject(By.desc(expectedDesc)) != null
            },
        )

        // Back to Home pauses the board; Home shows Continue and 0/1 played stat; Continue resumes.
        device.findObject(By.pkg(env.packageName).desc(SudokuE2eHarness.BACK_LABEL))!!.click()
        val continueBtn =
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.CONTINUE_BUTTON)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Continue button did not appear on home for an in-progress puzzle", continueBtn)
        SudokuE2eHarness.waitOrScrollFor(device, By.text(SudokuE2eHarness.WON_LABEL))
        val statsText =
            SudokuE2eHarness.pollForValue(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.findStatsCardText(env.instrumentation, SudokuE2eHarness.SIZE_SIX_LABEL)
            }
        assertNotNull("6x6 stats card missing on home", statsText)
        assertTrue("expected 0/1 on 6x6 stats card, got: $statsText", statsText!!.contains("0/1"))
        val continueBtnAfterScroll =
            SudokuE2eHarness.waitOrScrollUpFor(device, By.text(SudokuE2eHarness.CONTINUE_BUTTON))
        assertNotNull("Continue button lost after checking stats", continueBtnAfterScroll)
        continueBtnAfterScroll!!.click()
        assertTrue(
            "Continue did not restore the in-progress digit $expectedDesc",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(expectedDesc)) != null
            },
        )

        // Background via Home key (ON_PAUSE -> saveInProgress) and resume existing task.
        SudokuE2eHarness.goHome(env)
        assertTrue(
            "device did not leave sudoku after pressHome",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                device.currentPackageName != env.packageName
            },
        )
        SudokuE2eHarness.resumeExistingTask(env)
        assertTrue(
            "resuming from background did not restore the board with $expectedDesc",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.currentPackageName == env.packageName &&
                    device.findObject(By.desc(expectedDesc)) != null
            },
        )

        // Give Up dialog -> Confirm abandons the game, returns Home, and hides Continue.
        val giveUpAgain = SudokuE2eHarness.waitOrScrollFor(device, By.text(SudokuE2eHarness.GIVE_UP_BUTTON))
        assertNotNull("Give Up button missing after resume", giveUpAgain)
        giveUpAgain!!.click()
        SudokuE2eHarness.clickDialogButton(
            device = device,
            dialogTitle = SudokuE2eHarness.GIVE_UP_DIALOG_TITLE,
            buttonText = SudokuE2eHarness.GIVE_UP_BUTTON,
        )
        assertNotNull(
            "confirming Give Up did not return to home",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.NEW_GAME_BUTTON)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertTrue(
            "Continue button remained visible after confirming Give Up",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(SudokuE2eHarness.CONTINUE_BUTTON)) == null
            },
        )
        assertEquals(env.packageName, device.currentPackageName)
    }

    @Test
    fun winJourney_hintToCompletion_winOverlay_viewBoard_playAgain_andStatsUpdate() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        SudokuE2eHarness.startNewGame(
            device,
            SudokuE2eHarness.SIZE_SIX_LABEL,
            SudokuE2eHarness.DIFFICULTY_EASY_LABEL,
        )

        // Deterministically solve the 6x6 Easy puzzle by invoking Hint until Congratulations appears.
        var hintsTaken = 0
        val maxHints = BoardSize.SIX.cellCount
        while (
            hintsTaken < maxHints &&
            device.findObject(By.text(SudokuE2eHarness.CONGRATULATIONS_TITLE)) == null
        ) {
            val hint = device.findObject(By.text(SudokuE2eHarness.HINT_BUTTON)) ?: break
            hint.click()
            hintsTaken++
            val expectedHintsText = "${SudokuE2eHarness.HINTS_PREFIX}$hintsTaken"
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(SudokuE2eHarness.CONGRATULATIONS_TITLE)) != null ||
                    device.findObject(By.text(expectedHintsText)) != null
            }
        }

        assertNotNull(
            "win overlay never appeared after $hintsTaken hints",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.CONGRATULATIONS_TITLE)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "win overlay missing Time stat",
            device.findObject(By.textStartsWith(SudokuE2eHarness.TIME_PREFIX)),
        )
        assertNotNull(
            "win overlay missing Hints stat",
            device.findObject(By.textStartsWith(SudokuE2eHarness.HINTS_PREFIX)),
        )
        assertNotEquals(0, hintsTaken)

        // View Board -> Show Result round-trip on the win overlay.
        val viewBoardBtn =
            SudokuE2eHarness.pollForValue(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(SudokuE2eHarness.VIEW_BOARD_BUTTON))
            }
        assertNotNull("View Board button missing on win overlay", viewBoardBtn)
        viewBoardBtn!!.click()
        val showResultBtn =
            SudokuE2eHarness.pollForValue(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(SudokuE2eHarness.SHOW_RESULT_BUTTON))
            }
        assertNotNull("Show Result bar never appeared from win overlay", showResultBtn)
        showResultBtn!!.click()
        assertNotNull(
            "win overlay did not return after Show Result",
            SudokuE2eHarness.pollForValue(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(SudokuE2eHarness.CONGRATULATIONS_TITLE))
            },
        )

        // Play Again deals a fresh 6x6 Easy puzzle with blank cells and cleared hint count.
        val playAgainBtn =
            SudokuE2eHarness.pollForValue(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(SudokuE2eHarness.PLAY_AGAIN_BUTTON))
            }
        assertNotNull("Play Again button missing after Show Result", playAgainBtn)
        playAgainBtn!!.click()
        assertTrue(
            "Play Again did not deal a fresh unsolved board",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(SudokuE2eHarness.CONGRATULATIONS_TITLE)) == null &&
                    device.findObject(By.descContains(SudokuE2eHarness.EMPTY_SUFFIX)) != null &&
                    device.findObject(By.textStartsWith(SudokuE2eHarness.HINTS_PREFIX)) == null
            },
        )

        // Returning home shows 1 win out of 2 games played on the 6x6 statistics card.
        device.findObject(By.pkg(env.packageName).desc(SudokuE2eHarness.BACK_LABEL))!!.click()
        assertNotNull(
            "did not return home after Play Again",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.NEW_GAME_BUTTON)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        SudokuE2eHarness.waitOrScrollFor(device, By.text(SudokuE2eHarness.WON_LABEL))
        val statsText =
            SudokuE2eHarness.pollForValue(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness.findStatsCardText(env.instrumentation, SudokuE2eHarness.SIZE_SIX_LABEL)
            }
        assertNotNull("6x6 stats card missing after winning", statsText)
        assertTrue(
            "expected 1/2 on 6x6 stats card after win + play again, got: $statsText",
            statsText!!.contains("1/2"),
        )
        assertTrue(
            "expected recorded best time (mm:ss) on 6x6 stats card, got: $statsText",
            statsText.contains(":"),
        )
        assertEquals(env.packageName, device.currentPackageName)
    }

    @Test
    fun gameCenter_opensFromHome_displaysAchievements_andBackReturnsHome() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        val badges =
            device.wait(
                Until.findObject(By.desc(SudokuE2eHarness.BADGES_DESC)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Badges button missing from home top bar", badges)
        badges!!.click()

        assertNotNull(
            "Game Center screen never appeared",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.GAME_CENTER_TITLE)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Solved achievement missing in Game Center",
            device.wait(Until.findObject(By.text("Solved")), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Full House achievement missing in Game Center",
            device.findObject(By.text("Full House")),
        )

        val back =
            device.wait(
                Until.findObject(By.pkg(env.packageName).desc(SudokuE2eHarness.BACK_LABEL)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Back button missing on Game Center", back)
        back!!.click()
        assertNotNull(
            "Back from Game Center did not return to home",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.NEW_GAME_BUTTON)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(env.packageName, device.currentPackageName)
    }
}
