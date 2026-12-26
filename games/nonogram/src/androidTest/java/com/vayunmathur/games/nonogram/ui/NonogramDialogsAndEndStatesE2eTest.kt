package com.vayunmathur.games.nonogram.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.nonogram.data.GameMode
import com.vayunmathur.games.nonogram.data.sizeForLevel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E tests covering Nonogram confirmation dialogs, win/loss end states,
 * level advancement, and DataStore persistence across relaunch:
 * - Untouched board Restart skips confirmation dialog
 * - In-progress Restart confirmation dialog: Cancel preserves marks/hearts; Confirm clears & restores
 * - Out-of-hearts failure banner and Try Again full board reset
 * - Solving Level 1 shows Solved! + Next Level and advances cleanly to Level 2
 * - Board marks and selected mark mode persist across activity relaunch (while Undo resets)
 */
@RunWith(AndroidJUnit4::class)
class NonogramDialogsAndEndStatesE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext

    @Before
    fun setUp() {
        NonogramE2eHarness.finishAllActivities(instrumentation)
        NonogramE2eHarness.resetAppState(targetContext)
    }

    @After
    fun tearDown() {
        NonogramE2eHarness.finishAllActivities(instrumentation)
        NonogramE2eHarness.resetAppState(targetContext)
    }

    @Test
    fun restart_untouchedBoard_restartsWithoutConfirmationDialog() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val restartBtn =
            device.wait(
                Until.findObject(By.text(NonogramE2eHarness.RESTART_LABEL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Restart button missing", restartBtn)
        restartBtn!!.click()

        // Confirm dialog must NOT appear when no progress has been made.
        assertFalse(
            "Restart confirmation dialog should not open on an untouched board",
            NonogramE2eHarness.pollUntil(1_500L) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.RESTART_DIALOG_TITLE)
            },
        )
        assertTrue(NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)))
        assertTrue(NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.HINT_FILL))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun restartDialog_cancelPreservesMarksAndHearts_confirmClearsBoardAndRestoresHearts() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val size = puzzle.size
        val blankIndices = NonogramE2eHarness.initialBlankIndices(puzzle, GameMode.CASUAL, 1)
        val pictureIdx = blankIndices.first { puzzle.solution[it] }
        val wrongIdx =
            blankIndices.firstOrNull { idx ->
                !puzzle.solution[idx] && idx / size != pictureIdx / size && idx % size != pictureIdx % size
            } ?: blankIndices.first { !puzzle.solution[it] }

        val pictureDesc = NonogramE2eHarness.cellDesc(size, pictureIdx)
        val wrongDesc = NonogramE2eHarness.cellDesc(size, wrongIdx)

        // Create progress: one correct fill + one wrong fill (hearts drop to 2).
        NonogramE2eHarness.clickCell(device, pictureDesc)
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, pictureDesc) == NonogramE2eHarness.FILLED_STATE
            },
        )
        NonogramE2eHarness.clickCell(device, wrongDesc)
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, wrongDesc) == NonogramE2eHarness.REVEALED_STATE &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(2))
            },
        )

        // Open Restart dialog and tap Cancel: board state and hearts must remain untouched.
        device
            .wait(
                Until.findObject(By.text(NonogramE2eHarness.RESTART_LABEL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Restart confirmation dialog did not appear",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.RESTART_DIALOG_TITLE) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.RESTART_DIALOG_MESSAGE)
            },
        )
        assertTrue(
            "Failed to tap Cancel inside Restart dialog",
            NonogramE2eHarness.clickButtonInWindowContaining(
                instrumentation,
                device,
                NonogramE2eHarness.RESTART_DIALOG_TITLE,
                NonogramE2eHarness.CANCEL_LABEL,
            ),
        )
        assertTrue(
            "Restart dialog did not dismiss after Cancel",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.RESTART_DIALOG_TITLE)
            },
        )
        assertEquals(
            "Cancel must preserve filled cell",
            NonogramE2eHarness.FILLED_STATE,
            NonogramE2eHarness.stateOfExactDesc(instrumentation, pictureDesc),
        )
        assertEquals(
            "Cancel must preserve revealed blank",
            NonogramE2eHarness.REVEALED_STATE,
            NonogramE2eHarness.stateOfExactDesc(instrumentation, wrongDesc),
        )
        assertTrue(
            "Cancel must preserve spent heart count",
            NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(2)),
        )

        // Open Restart dialog again and confirm Restart: clears all marks, restores 3 hearts, disables Undo, restores hint.
        device
            .wait(
                Until.findObject(By.text(NonogramE2eHarness.RESTART_LABEL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Restart confirmation dialog did not reopen",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.RESTART_DIALOG_TITLE)
            },
        )
        assertTrue(
            "Failed to tap Restart confirm inside Restart dialog",
            NonogramE2eHarness.clickButtonInWindowContaining(
                instrumentation,
                device,
                NonogramE2eHarness.RESTART_DIALOG_TITLE,
                NonogramE2eHarness.RESTART_LABEL,
            ),
        )
        assertTrue(
            "Confirming Restart did not clear marks and restore 3 hearts",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.RESTART_DIALOG_TITLE) &&
                    NonogramE2eHarness.stateOfExactDesc(
                        instrumentation,
                        pictureDesc,
                    ) == NonogramE2eHarness.BLANK_STATE &&
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, wrongDesc) == NonogramE2eHarness.BLANK_STATE &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)) &&
                    NonogramE2eHarness.isButtonEnabled(instrumentation, NonogramE2eHarness.UNDO_LABEL) == false &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.HINT_FILL)
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun outOfHearts_showsFailureBanner_andTryAgainResetsBoard() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val size = puzzle.size
        val blankIndices = NonogramE2eHarness.initialBlankIndices(puzzle, GameMode.CASUAL, 1)
        val wrongCells = blankIndices.filter { !puzzle.solution[it] }.take(3)
        assertEquals("Expected 3 blank non-picture cells on Level 1", 3, wrongCells.size)

        // Spend all 3 hearts on wrong guesses.
        wrongCells.forEachIndexed { step, idx ->
            val desc = NonogramE2eHarness.cellDesc(size, idx)
            NonogramE2eHarness.clickCell(device, desc)
            val expectedHearts = 2 - step
            assertTrue(
                "Hearts did not drop to $expectedHearts after mistake ${step + 1}",
                NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, desc) == NonogramE2eHarness.REVEALED_STATE &&
                        NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(expectedHearts))
                },
            )
        }

        // Out of hearts banner + Try Again button replace Fill/Cross controls.
        assertTrue(
            "Out of hearts banner and Try Again button did not appear",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.OUT_OF_HEARTS_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.TRY_AGAIN_LABEL) &&
                    !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MARK_MODE_FILL)
            },
        )

        // Tap Try Again: restores 3 hearts, clears revealed blanks, and brings Fill/Cross controls back.
        device
            .wait(
                Until.findObject(By.text(NonogramE2eHarness.TRY_AGAIN_LABEL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Try Again did not reset failed board back to fresh Level 1",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.OUT_OF_HEARTS_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MARK_MODE_FILL) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)) &&
                    wrongCells.all { idx ->
                        NonogramE2eHarness.stateOfExactDesc(instrumentation, NonogramE2eHarness.cellDesc(size, idx)) ==
                            NonogramE2eHarness.BLANK_STATE
                    }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun winCasualLevel_showsSolvedAndNextLevel_advancesToLevel2() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val size = puzzle.size
        val pictureCells = puzzle.solution.indices.filter { puzzle.solution[it] }
        assertTrue("Level 1 must have picture cells to fill", pictureCells.isNotEmpty())

        for (idx in pictureCells) {
            val desc = NonogramE2eHarness.cellDesc(size, idx)
            NonogramE2eHarness.clickCell(device, desc)
            assertTrue(
                "Picture cell $desc did not become Filled",
                NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, desc) == NonogramE2eHarness.FILLED_STATE
                },
            )
        }

        // Win banner and Next Level button replace play controls.
        assertTrue(
            "Solved! banner and Next Level button did not appear after filling all picture cells",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SOLVED_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.NEXT_LEVEL_LABEL) &&
                    !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MARK_MODE_FILL)
            },
        )

        NonogramE2eHarness.dismissAchievementToastsIfPresent(instrumentation, device)

        // Tap Next Level: advances cleanly to Level 2 with fresh 3 hearts and play controls.
        device
            .wait(
                Until.findObject(By.text(NonogramE2eHarness.NEXT_LEVEL_LABEL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Next Level did not transition to fresh Level 2",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 2") &&
                    !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SOLVED_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MARK_MODE_FILL) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3))
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun boardProgressAndMarkMode_persistAcrossActivityRelaunch() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val size = puzzle.size
        val blankIndices = NonogramE2eHarness.initialBlankIndices(puzzle, GameMode.CASUAL, 1)
        val pictureIdx = blankIndices.first { puzzle.solution[it] }
        val crossIdx =
            blankIndices.firstOrNull { idx ->
                !puzzle.solution[idx] && idx / size != pictureIdx / size && idx % size != pictureIdx % size
            } ?: blankIndices.first { it != pictureIdx }

        val pictureDesc = NonogramE2eHarness.cellDesc(size, pictureIdx)
        val crossDesc = NonogramE2eHarness.cellDesc(size, crossIdx)

        // Fill one picture cell, switch to Cross mode, and cross another blank cell.
        NonogramE2eHarness.clickCell(device, pictureDesc)
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, pictureDesc) == NonogramE2eHarness.FILLED_STATE
            },
        )

        device
            .wait(
                Until.findObject(By.text(NonogramE2eHarness.MARK_MODE_CROSS)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isSegmentSelected(instrumentation, NonogramE2eHarness.MARK_MODE_CROSS) == true
            },
        )

        NonogramE2eHarness.clickCell(device, crossDesc)
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, crossDesc) == NonogramE2eHarness.CROSSED_STATE
            },
        )

        // Relaunch the activity from scratch without resetting DataStore.
        NonogramE2eHarness.finishAllActivities(instrumentation)
        NonogramE2eHarness.launchApp(instrumentation, device)

        assertTrue(
            "Board marks and Cross mark mode did not persist across relaunch",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 1") &&
                    NonogramE2eHarness.stateOfExactDesc(
                        instrumentation,
                        pictureDesc,
                    ) == NonogramE2eHarness.FILLED_STATE &&
                    NonogramE2eHarness.stateOfExactDesc(
                        instrumentation,
                        crossDesc,
                    ) == NonogramE2eHarness.CROSSED_STATE &&
                    NonogramE2eHarness.isSegmentSelected(instrumentation, NonogramE2eHarness.MARK_MODE_CROSS) == true &&
                    NonogramE2eHarness.isButtonEnabled(instrumentation, NonogramE2eHarness.UNDO_LABEL) == false &&
                    !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.HINT_CROSS)
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun awaitFreshLevel1Board() {
        val size = sizeForLevel(1)
        assertNotNull(
            "Fill mode toggle never appeared",
            device.wait(
                Until.findObject(By.text(NonogramE2eHarness.MARK_MODE_FILL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertTrue(
            "Fresh Level 1 board did not settle",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 1") &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.cellDesc(size, size * size - 1))
            },
        )
    }
}
