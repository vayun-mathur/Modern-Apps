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
 * Comprehensive E2E tests covering core Nonogram gameplay actions and board states:
 * - Fill vs Cross mark-mode toggle selection and dynamic how-to-play gesture hint
 * - Correct fill, wrong fill (revealed blank + heart loss), and locked-cell immunity
 * - Cross-mode tap and re-tap uncross without heart penalty
 * - Long-press alternate mark in both Fill and Cross modes
 * - Multi-cell drag stroke and single-tap Undo rollback
 * - Undo semantics (disabled when fresh, reverts marks, never refunds hearts or hides revealed blanks)
 * - Row completion auto-cross derivation, clue completion state, and Undo auto-cross retraction
 */
@RunWith(AndroidJUnit4::class)
class NonogramGameplayActionsE2eTest {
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
    fun markModeToggle_updatesSelectionAndHowToPlayHint_andHintHidesAfterFirstMove() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        assertTrue(
            "Fill segment should start selected",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isSegmentSelected(instrumentation, NonogramE2eHarness.MARK_MODE_FILL) == true
            },
        )
        assertTrue(
            "Fill gesture hint should show on fresh board",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.HINT_FILL)
            },
        )
        assertTrue(
            "Undo should be disabled on fresh board",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isButtonEnabled(instrumentation, NonogramE2eHarness.UNDO_LABEL) == false
            },
        )

        // Switch to Cross mode: selection and gesture hint update together.
        val crossBtn =
            device.wait(
                Until.findObject(By.text(NonogramE2eHarness.MARK_MODE_CROSS)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Cross toggle missing", crossBtn)
        crossBtn!!.click()

        assertTrue(
            "Cross segment did not become selected",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isSegmentSelected(instrumentation, NonogramE2eHarness.MARK_MODE_CROSS) == true
            },
        )
        assertTrue(
            "Cross gesture hint did not appear",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.HINT_CROSS)
            },
        )
        assertFalse(
            "Fill gesture hint should hide in Cross mode",
            NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.HINT_FILL),
        )

        // Switch back to Fill mode: gesture hint flips back.
        val fillBtn =
            device.wait(
                Until.findObject(By.text(NonogramE2eHarness.MARK_MODE_FILL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Fill toggle missing", fillBtn)
        fillBtn!!.click()
        assertTrue(
            "Fill gesture hint did not return",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.HINT_FILL)
            },
        )

        // Make one valid fill: gesture hint disappears and Undo becomes enabled.
        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val blankIndices = NonogramE2eHarness.initialBlankIndices(puzzle, GameMode.CASUAL, 1)
        val pictureCell = blankIndices.first { puzzle.solution[it] }
        val cellDesc = NonogramE2eHarness.cellDesc(puzzle.size, pictureCell)

        NonogramE2eHarness.clickCell(device, cellDesc)
        assertTrue(
            "Picture cell did not become Filled",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, cellDesc) == NonogramE2eHarness.FILLED_STATE
            },
        )
        assertTrue(
            "How-to-play hint did not hide after first move",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.HINT_FILL) &&
                    !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.HINT_CROSS)
            },
        )
        assertTrue(
            "Undo did not enable after first fill",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isButtonEnabled(instrumentation, NonogramE2eHarness.UNDO_LABEL) == true
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun fillMode_correctFill_wrongFill_andLockedCells() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val size = puzzle.size
        val blankIndices = NonogramE2eHarness.initialBlankIndices(puzzle, GameMode.CASUAL, 1)
        val pictureIdx = blankIndices.first { puzzle.solution[it] }
        val pictureRow = pictureIdx / size
        val pictureCol = pictureIdx % size
        // Choose a blank non-picture cell in a different row & column so filling pictureIdx cannot auto-cross it.
        val wrongIdx =
            blankIndices.firstOrNull { idx ->
                !puzzle.solution[idx] && idx / size != pictureRow && idx % size != pictureCol
            } ?: blankIndices.first { !puzzle.solution[it] }

        val pictureDesc = NonogramE2eHarness.cellDesc(size, pictureIdx)
        val wrongDesc = NonogramE2eHarness.cellDesc(size, wrongIdx)

        // 1. Correct fill: cell becomes Filled and hearts stay at 3.
        NonogramE2eHarness.clickCell(device, pictureDesc)
        assertTrue(
            "Correct fill did not mark $pictureDesc as Filled",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, pictureDesc) == NonogramE2eHarness.FILLED_STATE
            },
        )
        assertTrue(
            "Correct fill should keep 3 hearts",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.SHORT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3))
            },
        )

        // Re-tapping a locked Filled cell is a no-op and never costs a heart.
        NonogramE2eHarness.clickCell(device, pictureDesc)
        assertEquals(NonogramE2eHarness.FILLED_STATE, NonogramE2eHarness.stateOfExactDesc(instrumentation, pictureDesc))
        assertTrue(NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)))

        // 2. Wrong fill: cell becomes revealed blank and hearts drop from 3 to 2.
        NonogramE2eHarness.clickCell(device, wrongDesc)
        assertTrue(
            "Wrong fill did not mark $wrongDesc as revealed blank",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, wrongDesc) == NonogramE2eHarness.REVEALED_STATE
            },
        )
        assertTrue(
            "Wrong fill did not decrement hearts to 2",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(2))
            },
        )

        // Re-tapping a locked revealed blank never costs a second heart.
        NonogramE2eHarness.clickCell(device, wrongDesc)
        assertEquals(NonogramE2eHarness.REVEALED_STATE, NonogramE2eHarness.stateOfExactDesc(instrumentation, wrongDesc))
        assertTrue(NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(2)))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun crossMode_tapCross_andTapAgainUncrosses_withoutLosingHearts() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val blankIndices = NonogramE2eHarness.initialBlankIndices(puzzle, GameMode.CASUAL, 1)
        // Deliberately pick a picture cell to verify crossing a picture cell is a free note, not a mistake.
        val pictureIdx = blankIndices.first { puzzle.solution[it] }
        val cellDesc = NonogramE2eHarness.cellDesc(puzzle.size, pictureIdx)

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

        // First tap in Cross mode crosses the cell with no heart penalty.
        NonogramE2eHarness.clickCell(device, cellDesc)
        assertTrue(
            "Cross tap did not mark $cellDesc as Crossed out",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, cellDesc) == NonogramE2eHarness.CROSSED_STATE
            },
        )
        assertTrue(
            "Crossing a picture cell must not cost a heart",
            NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)),
        )

        // Second tap on the same cell in Cross mode removes the manual cross back to Blank.
        NonogramE2eHarness.clickCell(device, cellDesc)
        assertTrue(
            "Second Cross tap did not uncross $cellDesc back to Blank",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, cellDesc) == NonogramE2eHarness.BLANK_STATE
            },
        )
        assertTrue(NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun longPress_placesAlternateMarkInBothModes() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val blankIndices = NonogramE2eHarness.initialBlankIndices(puzzle, GameMode.CASUAL, 1)
        val pictureIndices = blankIndices.filter { puzzle.solution[it] }
        assertTrue("Expected at least 2 blank picture cells on Level 1", pictureIndices.size >= 2)
        val firstDesc = NonogramE2eHarness.cellDesc(puzzle.size, pictureIndices[0])
        val secondDesc = NonogramE2eHarness.cellDesc(puzzle.size, pictureIndices[1])

        // In Fill mode, long press crosses the cell instead of filling it.
        NonogramE2eHarness.longClickCell(device, firstDesc)
        assertTrue(
            "Long press in Fill mode did not cross $firstDesc",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, firstDesc) == NonogramE2eHarness.CROSSED_STATE
            },
        )
        assertTrue(NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)))

        // Switch to Cross mode: long press fills a picture cell instead of crossing it.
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

        NonogramE2eHarness.longClickCell(device, secondDesc)
        assertTrue(
            "Long press in Cross mode did not fill $secondDesc",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, secondDesc) == NonogramE2eHarness.FILLED_STATE
            },
        )
        assertTrue(NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun dragStroke_marksMultipleCellsAsSingleUndoableStroke() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val size = puzzle.size
        val blankIndices = NonogramE2eHarness.initialBlankIndices(puzzle, GameMode.CASUAL, 1)
        val adjacentPair =
            (0 until size)
                .firstNotNullOfOrNull { row ->
                    (0 until size - 1)
                        .map { col -> row * size + col to row * size + col + 1 }
                        .firstOrNull { (a, b) -> a in blankIndices && b in blankIndices }
                }
        assertNotNull("Expected two horizontally adjacent blank cells on Level 1", adjacentPair)
        val (firstIdx, secondIdx) = adjacentPair!!
        val firstDesc = NonogramE2eHarness.cellDesc(size, firstIdx)
        val secondDesc = NonogramE2eHarness.cellDesc(size, secondIdx)

        // Switch to Cross mode so dragging crosses both cells safely regardless of solution.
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

        NonogramE2eHarness.dragBetweenCells(device, firstDesc, secondDesc)
        assertTrue(
            "Drag stroke did not cross both $firstDesc and $secondDesc",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, firstDesc) == NonogramE2eHarness.CROSSED_STATE &&
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, secondDesc) == NonogramE2eHarness.CROSSED_STATE
            },
        )

        // One Undo tap reverts the entire two-cell drag stroke back to Blank.
        val undoBtn =
            device.wait(
                Until.findObject(By.text(NonogramE2eHarness.UNDO_LABEL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Undo button missing", undoBtn)
        undoBtn!!.click()
        assertTrue(
            "Single Undo did not revert both cells of the drag stroke",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, firstDesc) == NonogramE2eHarness.BLANK_STATE &&
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, secondDesc) == NonogramE2eHarness.BLANK_STATE
            },
        )
        assertTrue(
            "Undo should disable once the stroke stack is empty",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isButtonEnabled(instrumentation, NonogramE2eHarness.UNDO_LABEL) == false
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun undo_revertsFill_neverRefundsHeartOrHidesRevealedBlank() {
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

        // Step 1: Valid fill -> Filled, Undo enabled.
        NonogramE2eHarness.clickCell(device, pictureDesc)
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, pictureDesc) == NonogramE2eHarness.FILLED_STATE &&
                    NonogramE2eHarness.isButtonEnabled(instrumentation, NonogramE2eHarness.UNDO_LABEL) == true
            },
        )

        // Step 2: Wrong fill -> Revealed blank, hearts = 2.
        NonogramE2eHarness.clickCell(device, wrongDesc)
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, wrongDesc) == NonogramE2eHarness.REVEALED_STATE &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(2))
            },
        )

        // Step 3: Tap Undo -> reverts the valid fill, while revealed blank & 2 hearts stay intact.
        device
            .wait(
                Until.findObject(By.text(NonogramE2eHarness.UNDO_LABEL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Undo did not revert the valid fill back to Blank",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, pictureDesc) == NonogramE2eHarness.BLANK_STATE
            },
        )
        assertEquals(
            "Undo must never hide a revealed blank",
            NonogramE2eHarness.REVEALED_STATE,
            NonogramE2eHarness.stateOfExactDesc(instrumentation, wrongDesc),
        )
        assertTrue(
            "Undo must never refund a spent heart",
            NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(2)),
        )
        assertTrue(
            "Undo should disable when no reversible stroke remains",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isButtonEnabled(instrumentation, NonogramE2eHarness.UNDO_LABEL) == false
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun completingRow_autoCrossesRemainingBlanks_greysRowClues_andUndoClearsAutoCrosses() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        awaitFreshLevel1Board()

        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val size = puzzle.size
        val blankIndices = NonogramE2eHarness.initialBlankIndices(puzzle, GameMode.CASUAL, 1)

        // Pick a row that has both picture cells and initially-blank non-picture cells (and does not alone solve the board).
        val targetRow =
            (0 until size).firstOrNull { row ->
                val fills = (0 until size).map { row * size + it }.filter { puzzle.solution[it] }
                val blanks =
                    (0 until size)
                        .map {
                            row * size + it
                        }.filter { !puzzle.solution[it] && it in blankIndices }
                fills.isNotEmpty() && fills.size < puzzle.filledCount && blanks.isNotEmpty()
            }
        assertNotNull("Expected a mixed row on Level 1", targetRow)
        val row = targetRow!!
        val rowFills = (0 until size).map { row * size + it }.filter { puzzle.solution[it] }
        val rowBlanks = (0 until size).map { row * size + it }.filter { !puzzle.solution[it] && it in blankIndices }

        for (idx in rowBlanks) {
            assertEquals(
                NonogramE2eHarness.BLANK_STATE,
                NonogramE2eHarness.stateOfExactDesc(instrumentation, NonogramE2eHarness.cellDesc(size, idx)),
            )
        }

        // Fill every picture cell in the target row.
        for (idx in rowFills) {
            val desc = NonogramE2eHarness.cellDesc(size, idx)
            NonogramE2eHarness.clickCell(device, desc)
            assertTrue(
                "Cell $desc did not become Filled",
                NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, desc) == NonogramE2eHarness.FILLED_STATE
                },
            )
        }

        // Remaining blank cells in the completed row are auto-crossed, and all clues in that row become Completed.
        assertTrue(
            "Completing row ${row + 1} did not auto-cross its remaining blanks",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                rowBlanks.all { idx ->
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, NonogramE2eHarness.cellDesc(size, idx)) ==
                        NonogramE2eHarness.CROSSED_STATE
                }
            },
        )
        assertTrue(
            "Completing row ${row + 1} did not mark its clues Completed",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                val states = NonogramE2eHarness.clueStatesForRow(instrumentation, row + 1)
                states.isNotEmpty() && states.all { it == NonogramE2eHarness.CLUE_COMPLETED_STATE }
            },
        )

        // Undoing the final fill removes the fill and retracts the derived auto-crosses back to Blank.
        val lastFillDesc = NonogramE2eHarness.cellDesc(size, rowFills.last())
        device
            .wait(
                Until.findObject(By.text(NonogramE2eHarness.UNDO_LABEL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Undo did not revert $lastFillDesc and clear derived auto-crosses",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, lastFillDesc) == NonogramE2eHarness.BLANK_STATE &&
                    rowBlanks.all { idx ->
                        NonogramE2eHarness.stateOfExactDesc(instrumentation, NonogramE2eHarness.cellDesc(size, idx)) ==
                            NonogramE2eHarness.BLANK_STATE
                    }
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
            "Fresh Level 1 board did not settle with 3 hearts and ${size}x$size grid",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 1") &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.cellDesc(size, size * size - 1))
            },
        )
    }
}
