package com.vayunmathur.games.minesweeper.ui

import android.content.Context
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.minesweeper.data.BoardSize
import com.vayunmathur.games.minesweeper.data.Difficulty
import com.vayunmathur.games.minesweeper.data.GameConfig
import com.vayunmathur.games.minesweeper.data.InProgressField
import com.vayunmathur.games.minesweeper.data.MinesweeperStatsRepository
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.APP_NAME
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.BACK_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.CONTINUE_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.COVERED_SUFFIX
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.DIFF_EASY
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.DIFF_EXPERT
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.DIFF_HARD
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.DIFF_MEDIUM
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.DIG_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.EFFECT_TIMEOUT_MS
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.FIELD_SIZE_LABEL
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.FIRST_CELL_COVERED
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.FLAGGED_SUFFIX
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.FLAG_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.GAME_CENTER_ICON_DESC
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.GAME_CENTER_TITLE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.MINES_LABEL
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.NEW_FIELD_TITLE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.NEW_GAME_BUTTON
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.SHORT_WAIT_MS
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.SIZE_LARGE
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.SIZE_MEDIUM
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.SIZE_SMALL
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.STATS_HEADING
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.clearCache
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.clearPersistedState
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.clickDialogButton
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.coveredCount
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.launchFresh
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.openConfigDialog
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.pollUntil
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.selectDialogDifficulty
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.selectDialogSize
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.startFieldFromHome
import com.vayunmathur.games.minesweeper.ui.MinesweeperE2eHarness.waitObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for Minesweeper Home, statistics persistence,
 * field configuration combinations, Continue lifecycle, corrupted-preference
 * recovery, and Game Center achievements navigation.
 */
@RunWith(AndroidJUnit4::class)
class MinesweeperHomeAndConfigE2eTest {
    @After
    fun cleanUpPrefs() {
        clearPersistedState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun home_freshState_rendersTitleStatsAndNoContinue() {
        val (device, _, packageName) = launchFresh(clearState = true)

        assertNotNull(
            "app title never appeared on home",
            device.wait(Until.findObject(By.text(APP_NAME)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Statistics heading never appeared on home",
            device.wait(Until.findObject(By.text(STATS_HEADING)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "Continue button should not appear before any game is started",
            device.wait(Until.findObject(By.text(CONTINUE_BUTTON)), SHORT_WAIT_MS),
        )

        assertNotNull(
            "Small zero-stat card missing",
            device.wait(Until.findObject(By.desc("Small, 0 of 0 cleared")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Medium zero-stat card missing",
            device.wait(Until.findObject(By.desc("Medium, 0 of 0 cleared")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Large zero-stat card missing",
            device.wait(Until.findObject(By.desc("Large, 0 of 0 cleared")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun home_seededStats_displaysCountsAndBestTimesPerSize() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        clearPersistedState(targetContext)

        val repo = MinesweeperStatsRepository(targetContext)
        // Small: 3 played, 2 won, best time 45s -> 00:45
        repo.recordGamePlayed(BoardSize.SMALL, Difficulty.EASY)
        repo.recordGameWon(BoardSize.SMALL, Difficulty.EASY, 60)
        repo.recordGamePlayed(BoardSize.SMALL, Difficulty.EASY)
        repo.recordGameWon(BoardSize.SMALL, Difficulty.EASY, 45)
        repo.recordGamePlayed(BoardSize.SMALL, Difficulty.HARD)
        repo.recordGameLost(BoardSize.SMALL, Difficulty.HARD)
        // Medium: 2 played, 1 won, best time 72s -> 01:12
        repo.recordGamePlayed(BoardSize.MEDIUM, Difficulty.EXPERT)
        repo.recordGameWon(BoardSize.MEDIUM, Difficulty.EXPERT, 72)
        repo.recordGamePlayed(BoardSize.MEDIUM, Difficulty.MEDIUM)
        repo.recordGameLost(BoardSize.MEDIUM, Difficulty.MEDIUM)
        // Large: 2 played, 0 won, no best time
        repo.recordGamePlayed(BoardSize.LARGE, Difficulty.EASY)
        repo.recordGameLost(BoardSize.LARGE, Difficulty.EASY)
        repo.recordGamePlayed(BoardSize.LARGE, Difficulty.EXPERT)
        repo.recordGameLost(BoardSize.LARGE, Difficulty.EXPERT)

        val (device, _, packageName) = launchFresh(clearState = false)

        assertNotNull(
            "Small seeded stats card not rendered with best time",
            device.wait(
                Until.findObject(By.desc("Small, 2 of 3 cleared, best time 00:45")),
                CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Medium seeded stats card not rendered with best time",
            device.wait(
                Until.findObject(By.desc("Medium, 1 of 2 cleared, best time 01:12")),
                CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Large seeded stats card not rendered",
            device.wait(
                Until.findObject(By.desc("Large, 0 of 2 cleared")),
                CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun home_corruptedPrefs_recoversCleanlyWithoutCrash() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        clearPersistedState(targetContext)

        targetContext
            .getSharedPreferences(MinesweeperStatsRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .edit(commit = true) {
                putString("stats_SMALL__EASY", "{not-valid-json")
                putInt("stats_MEDIUM__MEDIUM", 12345)
            }
        targetContext
            .getSharedPreferences(InProgressField.PREFS_NAME, Context.MODE_PRIVATE)
            .edit(commit = true) {
                putString("MEDIUM_MEDIUM", "corrupted")
                putInt("SMALL_EASY", 99)
            }

        val (device, _, packageName) = launchFresh(clearState = false)

        assertNotNull(
            "Small stat card did not recover to 0/0",
            device.wait(Until.findObject(By.desc("Small, 0 of 0 cleared")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Medium stat card did not recover to 0/0",
            device.wait(Until.findObject(By.desc("Medium, 0 of 0 cleared")), CONTENT_TIMEOUT_MS),
        )

        startFieldFromHome(device, SIZE_SMALL, DIFF_EASY)
        assertEquals(80, coveredCount(device))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun configDialog_allBoardSizesAndDifficulties_updateLiveMineSummaryAndBackDismisses() {
        val (device, _, packageName) = launchFresh(clearState = true)

        openConfigDialog(device)
        assertNotNull(
            "Field size heading missing in dialog",
            device.wait(Until.findObject(By.text(FIELD_SIZE_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Mines heading missing in dialog",
            device.wait(Until.findObject(By.text(MINES_LABEL)), CONTENT_TIMEOUT_MS),
        )
        // Default Medium / Medium summary.
        assertNotNull(
            "default mine summary 21 mines in 140 cells missing",
            device.wait(Until.findObject(By.desc("21 mines in 140 cells")), CONTENT_TIMEOUT_MS),
        )

        val expectedMatrix =
            listOf(
                Triple(SIZE_SMALL, DIFF_EASY, "8 mines in 80 cells"),
                Triple(SIZE_SMALL, DIFF_MEDIUM, "12 mines in 80 cells"),
                Triple(SIZE_SMALL, DIFF_HARD, "15 mines in 80 cells"),
                Triple(SIZE_SMALL, DIFF_EXPERT, "18 mines in 80 cells"),
                Triple(SIZE_MEDIUM, DIFF_EASY, "14 mines in 140 cells"),
                Triple(SIZE_MEDIUM, DIFF_MEDIUM, "21 mines in 140 cells"),
                Triple(SIZE_MEDIUM, DIFF_HARD, "27 mines in 140 cells"),
                Triple(SIZE_MEDIUM, DIFF_EXPERT, "32 mines in 140 cells"),
                Triple(SIZE_LARGE, DIFF_EASY, "22 mines in 216 cells"),
                Triple(SIZE_LARGE, DIFF_MEDIUM, "32 mines in 216 cells"),
                Triple(SIZE_LARGE, DIFF_HARD, "41 mines in 216 cells"),
                Triple(SIZE_LARGE, DIFF_EXPERT, "50 mines in 216 cells"),
            )

        for ((sizeLabel, diffLabel, expectedSummaryDesc) in expectedMatrix) {
            selectDialogSize(device, sizeLabel)
            selectDialogDifficulty(device, diffLabel)
            assertNotNull(
                "summary '$expectedSummaryDesc' did not appear for $sizeLabel/$diffLabel",
                device.wait(Until.findObject(By.desc(expectedSummaryDesc)), EFFECT_TIMEOUT_MS),
            )
        }

        // Dismissing via Back returns to Home without dealing a board.
        clickDialogButton(device, NEW_FIELD_TITLE, BACK_BUTTON)
        assertTrue(
            "New Field dialog did not dismiss after tapping Back",
            pollUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.text(FIELD_SIZE_LABEL)) == null },
        )
        assertNull(
            "board should not have opened after dismissing dialog",
            device.findObject(By.text(DIG_BUTTON)),
        )
        assertNull(
            "Continue should not appear after dismissing dialog with no active game",
            device.findObject(By.text(CONTINUE_BUTTON)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun configDialog_eachBoardSize_dealsExactGridDimensionsAndRemembersLastConfig() {
        val (device, _, packageName) = launchFresh(clearState = true)

        // Small (8 cols x 10 rows = 80 cells), Easy = 8 mines.
        startFieldFromHome(device, SIZE_SMALL, DIFF_EASY)
        assertNotNull(
            "Small header missing 8 mines",
            device.wait(Until.findObject(By.textContains("8 mines")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Small counter missing 8 mines remaining",
            device.wait(Until.findObject(By.desc("8 mines remaining")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Small bottom-right corner Row 10, column 8 missing",
            device.wait(Until.findObject(By.desc("Row 10, column 8, Covered")), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "Small grid should not have Row 11",
            device.findObject(By.descStartsWith("Row 11,")),
        )
        assertEquals(80, coveredCount(device))
        navigateBackToHome(device)

        // Medium (10 cols x 14 rows = 140 cells), Hard = 27 mines.
        startFieldFromHome(device, SIZE_MEDIUM, DIFF_HARD)
        assertNotNull(
            "Medium header missing 27 mines",
            device.wait(Until.findObject(By.textContains("27 mines")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Medium counter missing 27 mines remaining",
            device.wait(Until.findObject(By.desc("27 mines remaining")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Medium bottom-right corner Row 14, column 10 missing",
            device.wait(Until.findObject(By.desc("Row 14, column 10, Covered")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(140, coveredCount(device))
        navigateBackToHome(device)

        // Large (12 cols x 18 rows = 216 cells), Expert = 50 mines.
        startFieldFromHome(device, SIZE_LARGE, DIFF_EXPERT)
        assertNotNull(
            "Large header missing 50 mines",
            device.wait(Until.findObject(By.textContains("50 mines")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Large counter missing 50 mines remaining",
            device.wait(Until.findObject(By.desc("50 mines remaining")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Large bottom-right corner Row 18, column 12 missing",
            device.wait(Until.findObject(By.desc("Row 18, column 12, Covered")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(216, coveredCount(device))
        navigateBackToHome(device)

        // Opening New Field again is seeded with the last-played config (Large / Expert -> 50 / 216).
        openConfigDialog(device)
        assertNotNull(
            "New Field dialog did not preserve last-played Large/Expert config",
            device.wait(Until.findObject(By.desc("50 mines in 216 cells")), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, NEW_FIELD_TITLE, BACK_BUTTON)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun home_continueButton_resumesExactInProgressBoardAndPersistsSave() {
        val (device, targetContext, packageName) = launchFresh(clearState = true)

        startFieldFromHome(device, SIZE_SMALL, DIFF_MEDIUM)
        val firstCell = device.wait(Until.findObject(By.desc(FIRST_CELL_COVERED)), CONTENT_TIMEOUT_MS)
        assertNotNull("first covered cell missing", firstCell)
        firstCell!!.click()

        assertTrue(
            "first dig did not open cells",
            pollUntil(EFFECT_TIMEOUT_MS) { coveredCount(device) < 80 },
        )

        // Flag one covered cell so we can verify exact state preservation on Continue.
        waitObject(device, By.text(FLAG_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        clearCache()
        val coveredTarget =
            device
                .findObjects(By.descContains(COVERED_SUFFIX))
                .first { it.contentDescription?.endsWith(COVERED_SUFFIX) == true }
        val flaggedPos = coveredTarget.contentDescription!!.removeSuffix(COVERED_SUFFIX)
        coveredTarget.click()
        assertTrue(
            "cell $flaggedPos did not become Flagged",
            pollUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.desc(flaggedPos + FLAGGED_SUFFIX)) != null },
        )
        assertNotNull(
            "mine counter did not decrement to 11",
            waitObject(device, By.desc("11 mines remaining"), EFFECT_TIMEOUT_MS),
        )
        val coveredAfterFlag = coveredCount(device)

        // Leave to Home via top-bar Back.
        navigateBackToHome(device)
        assertNotNull(
            "Continue button did not appear on home for active game",
            device.wait(Until.findObject(By.text(CONTINUE_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Small stat card did not record 1 played game",
            device.wait(Until.findObject(By.desc("Small, 0 of 1 cleared")), CONTENT_TIMEOUT_MS),
        )

        // Debounced/lifecycle persistence writes the active field to InProgressField.
        val expectedConfig = GameConfig(BoardSize.SMALL, Difficulty.MEDIUM)
        assertTrue(
            "in-progress field was not persisted to SharedPreferences",
            pollUntil(EFFECT_TIMEOUT_MS) { InProgressField(targetContext).load(expectedConfig) != null },
        )

        // Opening and dismissing New Field config must not disturb the active game.
        openConfigDialog(device)
        selectDialogSize(device, SIZE_LARGE)
        selectDialogDifficulty(device, DIFF_EXPERT)
        clickDialogButton(device, NEW_FIELD_TITLE, BACK_BUTTON)
        val continueBtn = device.wait(Until.findObject(By.text(CONTINUE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Continue vanished after dismissing config dialog", continueBtn)

        // Resuming restores the exact flagged cell, mine counter, and covered count.
        continueBtn!!.click()
        assertNotNull(
            "resumed board did not preserve flagged cell $flaggedPos",
            device.wait(Until.findObject(By.desc(flaggedPos + FLAGGED_SUFFIX)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "resumed board did not preserve 11 mines remaining",
            device.wait(Until.findObject(By.desc("11 mines remaining")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(coveredAfterFlag, coveredCount(device))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun gameCenter_opensAchievementsListAndNavigatesBackToHome() {
        val (device, _, packageName) = launchFresh(clearState = true)

        val trophy = device.wait(Until.findObject(By.desc(GAME_CENTER_ICON_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Game Center trophy action never appeared on home", trophy)
        trophy!!.click()

        assertNotNull(
            "Game Center screen title never appeared",
            device.wait(Until.findObject(By.text(GAME_CENTER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Swept achievement never loaded in Game Center",
            device.wait(Until.findObject(By.text("Swept")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Swept achievement description missing",
            device.wait(Until.findObject(By.text("Clear your first field!")), CONTENT_TIMEOUT_MS),
        )

        val back = device.wait(Until.findObject(By.desc(BACK_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Back button missing on Game Center", back)
        back!!.click()

        assertNotNull(
            "home New Game button never returned after leaving Game Center",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "home Statistics heading missing after leaving Game Center",
            device.wait(Until.findObject(By.text(STATS_HEADING)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun navigateBackToHome(device: androidx.test.uiautomator.UiDevice) {
        val back = device.wait(Until.findObject(By.desc(BACK_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Back navigation button missing on board", back)
        back!!.click()
        assertNotNull(
            "home New Game button never appeared after tapping Back",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
    }
}
