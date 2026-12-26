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
 * Core gameplay journey: launch home, start a puzzle with the default inline config (9x9 Medium),
 * select a cell, take a hint, and verify the board updates and stays in front.
 */
@RunWith(AndroidJUnit4::class)
class GamePlayTest {
    @Test
    fun launch_newPuzzleDefaultConfig_hint_staysOnBoard() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        SudokuE2eHarness.startNewGame(device)

        assertNotNull(
            "default 9x9 Medium title never appeared on the board",
            device.wait(Until.findObject(By.text("9x9 · Medium")), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "give up button never appeared on the sudoku board",
            SudokuE2eHarness.waitOrScrollFor(device, By.text(SudokuE2eHarness.GIVE_UP_BUTTON)),
        )

        val cell =
            device.wait(
                Until.findObject(By.descContains(SudokuE2eHarness.CELL_FIRST_PREFIX)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("no sudoku cell appeared to select", cell)
        cell!!.click()

        val hint =
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.HINT_BUTTON)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("hint button never appeared on the sudoku board", hint)
        hint!!.click()

        assertTrue(
            "hint count did not increment to 1 after taking a hint",
            SudokuE2eHarness.pollUntil(SudokuE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text("${SudokuE2eHarness.HINTS_PREFIX}1")) != null
            },
        )
        assertNotNull(
            "sudoku board vanished after taking a hint",
            device.wait(Until.findObject(By.text(SudokuE2eHarness.ERASE_BUTTON)), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(env.packageName, device.currentPackageName)
    }
}
