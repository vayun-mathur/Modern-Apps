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
 * Full E2E launch check: grants permissions, launches Sudoku into `Route.Home`, and verifies every
 * primary home section renders cleanly with no permission gate or crash.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Test
    fun launch_grantsPermissions_showsHome() {
        val env = SudokuE2eHarness.launchFreshHome()
        val device = env.device

        assertNotNull(
            "app title never appeared on home",
            device.wait(Until.findObject(By.text(SudokuE2eHarness.APP_NAME)), SudokuE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "board size heading never appeared on home",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.BOARD_SIZE_LABEL)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "difficulty heading never appeared on home",
            device.wait(
                Until.findObject(By.text(SudokuE2eHarness.DIFFICULTY_LABEL)),
                SudokuE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "statistics heading never appeared on home",
            SudokuE2eHarness.waitOrScrollFor(device, By.text(SudokuE2eHarness.STATISTICS_LABEL)),
        )
        // Fresh state has no in-progress puzzle, so Continue stays hidden.
        assertNull(
            "continue button unexpectedly appeared on a fresh install",
            device.findObject(By.text(SudokuE2eHarness.CONTINUE_BUTTON)),
        )
        assertEquals(env.packageName, device.currentPackageName)
    }
}
