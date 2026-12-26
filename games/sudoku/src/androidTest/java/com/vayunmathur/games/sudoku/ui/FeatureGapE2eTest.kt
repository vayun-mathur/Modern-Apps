package com.vayunmathur.games.sudoku.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E: selecting non-default board sizes and difficulties on HomeScreen before
 * starting, including 12x12 hex-letter keys (A/B/C) and 6x6 compact pad bounds.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun homeConfig_twelveByTwelveExpert_newGame_showsGridChrome() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        assertNotNull(
            "board size config never appeared on sudoku home",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.BOARD_SIZE_LABEL)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "difficulty config never appeared on sudoku home",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.DIFFICULTY_LABEL)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        SudokuE2eHarness.startNewGame(
            device = device,
            sizeLabel = SudokuE2eHarness.SIZE_TWELVE_LABEL,
            difficultyLabel = SudokuE2eHarness.DIFFICULTY_EXPERT_LABEL,
        )

        assertNotNull(
            "12x12 Expert title never appeared",
            device.wait(Until.findObject(By.text("12x12 · Expert")), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "12x12 letter key A never appeared on the number pad",
            device.wait(Until.findObject(By.desc("Enter A")), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "12x12 letter key C never appeared on the number pad",
            device.wait(Until.findObject(By.desc("Enter C")), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "hint button never appeared on the sudoku board",
            device.wait(Until.findObject(By.text(SudokuE2eHarness.HINT_BUTTON)), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(env.packageName, device.currentPackageName)
    }

    @Test
    fun homeConfig_sixBySixEasy_newGame_showsGridChrome() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        SudokuE2eHarness.startNewGame(
            device = device,
            sizeLabel = SudokuE2eHarness.SIZE_SIX_LABEL,
            difficultyLabel = SudokuE2eHarness.DIFFICULTY_EASY_LABEL,
        )

        assertNotNull(
            "6x6 Easy title never appeared",
            device.wait(Until.findObject(By.text("6x6 · Easy")), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "6x6 digit key 6 never appeared",
            device.wait(Until.findObject(By.desc("Enter 6")), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "6x6 number pad unexpectedly exposed digit key 7",
            device.findObject(By.desc("Enter 7")),
        )
        assertNotNull(
            "hint button never appeared on the sudoku board",
            device.wait(Until.findObject(By.text(SudokuE2eHarness.HINT_BUTTON)), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(env.packageName, device.currentPackageName)
    }
}
