package com.vayunmathur.games.sudoku.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect journey: entering a digit updates the cell description and state, undo clears it, and
 * pencil mode relabels the pad and writes a note mark without filling the cell value.
 */
@RunWith(AndroidJUnit4::class)
class EffectJourneyTest {
    @Test
    fun enterDigit_pencilNote_undo_cellStateChangesEachTime() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        SudokuE2eHarness.startNewGame(device)

        val emptyCell =
            device.wait(
                Until.findObject(By.descContains(SudokuE2eHarness.EMPTY_SUFFIX)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("no empty sudoku cell appeared to write in", emptyCell)
        val cellDesc = emptyCell!!.contentDescription
        val positionDesc = cellDesc.removeSuffix(SudokuE2eHarness.EMPTY_SUFFIX)
        emptyCell.click()

        // Effect 1: entering digit 5 rewrites the cell description from "..., empty" to "..., 5".
        val digitKey = device.wait(Until.findObject(By.desc("Enter 5")), SudokuE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("digit key 5 never appeared on the number pad", digitKey)
        digitKey!!.click()
        assertTrue(
            "cell did not show digit 5 after entering it (looking for '$positionDesc, 5')",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("$positionDesc, 5")) != null
            },
        )
        assertTrue(
            "entered digit was not spoken as entered state for $positionDesc",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.SHORT_TIMEOUT_MS) {
                SudokuE2eHarness
                    .stateOf(env.instrumentation, positionDesc)
                    ?.contains(SudokuE2eHarness.ENTERED_STATE) == true
            },
        )

        // Effect 2: Undo removes the digit; the cell reads empty again.
        val undo =
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.UNDO_BUTTON)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("undo button never appeared on the sudoku board", undo)
        undo!!.click()
        assertTrue(
            "undo did not clear digit 5 from $positionDesc",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(cellDesc)) != null
            },
        )

        // Effect 3: Notes (pencil) mode relabels keys to "Note X" and records notes without writing a digit.
        val notes =
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.NOTES_BUTTON)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("notes toggle never appeared on the sudoku board", notes)
        notes!!.click()
        val noteKey = device.wait(Until.findObject(By.desc("Note 3")), SudokuE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("notes mode did not relabel the digit keys (no 'Note 3' key)", noteKey)
        device.findObject(By.desc(cellDesc))!!.click()
        noteKey!!.click()
        assertTrue(
            "pencil mark 3 did not appear in the cell state for $positionDesc",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                SudokuE2eHarness
                    .stateOf(env.instrumentation, positionDesc)
                    ?.contains("${SudokuE2eHarness.NOTES_STATE} 3") == true
            },
        )
        assertNotNull(
            "pencil mode wrote a real digit into $positionDesc",
            device.findObject(By.desc(cellDesc)),
        )
        assertEquals(env.packageName, device.currentPackageName)
    }
}
