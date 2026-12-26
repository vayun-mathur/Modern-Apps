package com.vayunmathur.games.nonogram.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.nonogram.data.DAILY_SIZE
import com.vayunmathur.games.nonogram.data.GameMode
import com.vayunmathur.games.nonogram.data.STARTING_HEARTS
import com.vayunmathur.games.nonogram.data.StoredBoard
import com.vayunmathur.games.nonogram.platform.NonogramViewModel
import com.vayunmathur.library.util.DailyChallengeStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E tests covering mode selection, size/difficulty progression,
 * Daily Challenge completion, Game Center achievements, and Daily Reminder settings:
 * - GameModeChooser dropdown: open, dismiss without changing, switch Levels <-> Daily, separate board persistence
 * - Size & difficulty tiers across progression: 5x5 EASY (Level 1), 10x10 STANDARD (Level 9), 15x15 HARD (Level 21)
 * - Daily Challenge win flow: Solved!, Come back tomorrow note, no Next Level button, streak increment
 * - Game Center screen: opens from top-bar Badges icon, renders unlocked & progress achievements, navigates Back
 * - Daily Reminder settings dialog: toggle OFF/ON, disabled vs enabled Reminder time, TimePicker Cancel & Save,
 *   Done dismiss, and persisted state across dialog reopen
 */
@RunWith(AndroidJUnit4::class)
class NonogramModesLevelsAndChromeE2eTest {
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
    fun modeChooser_openDismissAndSwitchBetweenLevelsAndDaily_preservesSeparateBoards() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        assertTrue(
            "Level 1 board did not settle",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 1") &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MARK_MODE_FILL)
            },
        )

        // Open mode chooser dropdown, verify both options render, then dismiss with Back.
        device.wait(Until.findObject(By.text("Level 1")), NonogramE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Mode chooser menu did not show Levels and Daily options",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MODE_LEVELS_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MODE_DAILY_LABEL)
            },
        )
        device.pressBack()
        assertTrue(
            "Dismissing mode chooser should keep Level 1 active",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MODE_LEVELS_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, "Level 1")
            },
        )

        // Cross one blank cell on Level 1 (Casual).
        val casualPuzzle = NonogramE2eHarness.puzzleForLevel(1)
        val casualBlankIdx = NonogramE2eHarness.initialBlankIndices(casualPuzzle, GameMode.CASUAL, 1).first()
        val casualCellDesc = NonogramE2eHarness.cellDesc(casualPuzzle.size, casualBlankIdx)
        device
            .wait(
                Until.findObject(By.text(NonogramE2eHarness.MARK_MODE_CROSS)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        NonogramE2eHarness.clickCell(device, casualCellDesc)
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, casualCellDesc) == NonogramE2eHarness.CROSSED_STATE
            },
        )

        // Switch to Daily via mode chooser: 10x10 board and 0 day streak appear.
        device.wait(Until.findObject(By.text("Level 1")), NonogramE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MODE_DAILY_LABEL)
            },
        )
        assertTrue(
            "Failed to select Daily in mode chooser",
            NonogramE2eHarness.clickButtonInWindowContaining(
                instrumentation,
                device,
                NonogramE2eHarness.MODE_LEVELS_LABEL,
                NonogramE2eHarness.MODE_DAILY_LABEL,
            ),
        )
        assertTrue(
            "Daily 10x10 board did not load with streak text",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MODE_DAILY_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.dayStreakText(0)) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.cellDesc(DAILY_SIZE, 99))
            },
        )

        // Cross a distinct blank cell on the Daily board.
        val today = DailyChallengeStore(targetContext, NonogramViewModel.DAILY_KEY_PREFIX).todayEpochDay()
        val dailyPuzzle = NonogramE2eHarness.puzzleForDaily(today)
        val dailyBlankIdx = NonogramE2eHarness.initialBlankIndices(dailyPuzzle, GameMode.DAILY, 1).first()
        val dailyCellDesc = NonogramE2eHarness.cellDesc(DAILY_SIZE, dailyBlankIdx)
        NonogramE2eHarness.clickCell(device, dailyCellDesc)
        assertTrue(
            "Cross on Daily cell $dailyCellDesc did not apply",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.stateOfExactDesc(instrumentation, dailyCellDesc) == NonogramE2eHarness.CROSSED_STATE
            },
        )

        // Switch back to Levels: 5x5 grid returns with Casual's cross still preserved.
        device
            .wait(
                Until.findObject(By.text(NonogramE2eHarness.MODE_DAILY_LABEL)),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MODE_LEVELS_LABEL)
            },
        )
        assertTrue(
            "Failed to select Levels in mode chooser",
            NonogramE2eHarness.clickButtonInWindowContaining(
                instrumentation,
                device,
                NonogramE2eHarness.MODE_DAILY_LABEL,
                NonogramE2eHarness.MODE_LEVELS_LABEL,
            ),
        )
        assertTrue(
            "Returning to Levels did not restore 5x5 Level 1 with its saved cross",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 1") &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.cellDesc(5, 24)) &&
                    !NonogramE2eHarness.hasExactDesc(instrumentation, "Row 6, column 1") &&
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, casualCellDesc) ==
                    NonogramE2eHarness.CROSSED_STATE
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun levelProgression_renders5x5Easy_10x10Standard_and15x15HardBoards() {
        // Tier 1: Level 1 -> 5x5 EASY.
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        assertTrue(
            "Level 1 did not render 5x5 board with clues and hearts",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 1") &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, "Row 5, column 5") &&
                    !NonogramE2eHarness.hasExactDesc(instrumentation, "Row 6, column 1") &&
                    NonogramE2eHarness.clueStatesForRow(instrumentation, 1).isNotEmpty()
            },
        )

        // Tier 2: Level 9 -> 10x10 STANDARD.
        NonogramE2eHarness.finishAllActivities(instrumentation)
        NonogramE2eHarness.resetAppState(targetContext, level = 9)
        NonogramE2eHarness.launchApp(instrumentation, device)
        assertTrue(
            "Level 9 did not render 10x10 STANDARD board",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 9") &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MARK_MODE_FILL) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, "Row 10, column 10") &&
                    !NonogramE2eHarness.hasExactDesc(instrumentation, "Row 11, column 1")
            },
        )

        // Tier 3: Level 21 -> 15x15 HARD.
        NonogramE2eHarness.finishAllActivities(instrumentation)
        NonogramE2eHarness.resetAppState(targetContext, level = 21)
        NonogramE2eHarness.launchApp(instrumentation, device)
        assertTrue(
            "Level 21 did not render 15x15 HARD board",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 21") &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MARK_MODE_FILL) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, NonogramE2eHarness.heartsDesc(3)) &&
                    NonogramE2eHarness.hasExactDesc(instrumentation, "Row 15, column 15")
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun dailyChallenge_completingFinalCell_showsSolvedComeBackTomorrowAndIncrementsStreak() {
        val today = DailyChallengeStore(targetContext, NonogramViewModel.DAILY_KEY_PREFIX).todayEpochDay()
        val dailyPuzzle = NonogramE2eHarness.puzzleForDaily(today)
        val pictureCells = dailyPuzzle.solution.indices.filter { dailyPuzzle.solution[it] }
        assertTrue("Daily puzzle must have picture cells", pictureCells.size >= 2)
        val finalCellIdx = pictureCells.last()
        val finalCellDesc = NonogramE2eHarness.cellDesc(DAILY_SIZE, finalCellIdx)

        NonogramE2eHarness.resetAppState(
            context = targetContext,
            mode = GameMode.DAILY,
            dailyBoard =
                StoredBoard(
                    filled = pictureCells.dropLast(1).toSet(),
                    hearts = STARTING_HEARTS,
                ),
        )

        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        assertTrue(
            "Seeded Daily board did not appear ready for final cell",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MODE_DAILY_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.dayStreakText(0)) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MARK_MODE_FILL) &&
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, finalCellDesc) ==
                    NonogramE2eHarness.BLANK_STATE
            },
        )

        // Tap the final cell to solve today's Daily challenge.
        NonogramE2eHarness.clickCell(device, finalCellDesc)
        assertTrue(
            "Daily completion did not show Solved!, come-back note, and 1 day streak",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SOLVED_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.DAILY_COME_BACK_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.dayStreakText(1))
            },
        )
        assertFalse(
            "Daily win must not offer Next Level button",
            NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.NEXT_LEVEL_LABEL),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun gameCenter_opensFromTopBar_displaysAchievements_andNavigatesBack() {
        val puzzle = NonogramE2eHarness.puzzleForLevel(1)
        val pictureCells = puzzle.solution.indices.filter { puzzle.solution[it] }
        val finalCellDesc = NonogramE2eHarness.cellDesc(puzzle.size, pictureCells.last())

        // Pre-seed Level 1 one fill away from a flawless win so achievements unlock cleanly.
        NonogramE2eHarness.resetAppState(
            context = targetContext,
            level = 1,
            mode = GameMode.CASUAL,
            casualBoard =
                StoredBoard(
                    filled = pictureCells.dropLast(1).toSet(),
                    hearts = STARTING_HEARTS,
                ),
        )

        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        assertTrue(
            "Seeded Level 1 did not appear",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, "Level 1") &&
                    NonogramE2eHarness.stateOfExactDesc(instrumentation, finalCellDesc) ==
                    NonogramE2eHarness.BLANK_STATE
            },
        )

        // Complete Level 1 cleanly to trigger achievement unlocks.
        NonogramE2eHarness.clickCell(device, finalCellDesc)
        assertTrue(
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SOLVED_LABEL)
            },
        )
        NonogramE2eHarness.dismissAchievementToastsIfPresent(instrumentation, device)

        // Open Game Center from top-bar Badges icon.
        val badgesBtn =
            NonogramE2eHarness.waitForObject(
                instrumentation,
                device,
                By.pkg(packageName).desc(NonogramE2eHarness.BADGES_CD),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Game Center Badges button missing from top bar", badgesBtn)
        badgesBtn!!.click()

        assertTrue(
            "Game Center screen did not display Nonogram achievements",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.GAME_CENTER_TITLE) &&
                    NonogramE2eHarness.hasExactText(instrumentation, "Picture Perfect") &&
                    NonogramE2eHarness.hasExactText(instrumentation, "Careful Reader")
            },
        )

        // Navigate Back to the board cleanly.
        val backBtn =
            NonogramE2eHarness.waitForObject(
                instrumentation,
                device,
                By.pkg(packageName).desc(NonogramE2eHarness.BACK_CD),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Back button missing on Game Center screen", backBtn)
        backBtn!!.click()

        assertTrue(
            "Back from Game Center did not return to game board",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.GAME_CENTER_TITLE) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SOLVED_LABEL)
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun dailyReminderDialog_toggleEnable_timePickerCancelAndSave_andPersistenceAcrossReopen() {
        val packageName = NonogramE2eHarness.launchApp(instrumentation, device)
        assertNotNull(
            "Board never appeared",
            NonogramE2eHarness.waitForObject(
                instrumentation,
                device,
                By.text(NonogramE2eHarness.MARK_MODE_FILL),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Open Daily Reminder dialog from top-bar bell button.
        openReminderDialog(packageName)
        assertTrue(
            "Reminder dialog did not show Reminders section, toggle, default 20:00 time, and Done",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.REMINDERS_SECTION_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.DAILY_REMINDER_SWITCH_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.REMINDER_TIME_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.DEFAULT_REMINDER_TIME) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.DONE_LABEL) &&
                    NonogramE2eHarness.isSwitchChecked(
                        instrumentation,
                        NonogramE2eHarness.DAILY_REMINDER_SWITCH_LABEL,
                    ) ==
                    false
            },
        )

        // While reminder is disabled, tapping Reminder time must NOT open the time picker dialog.
        NonogramE2eHarness
            .waitForObject(
                instrumentation,
                device,
                By.text(NonogramE2eHarness.REMINDER_TIME_LABEL),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertFalse(
            "Time picker must stay closed when daily reminder is disabled",
            NonogramE2eHarness.pollUntil(1_500L) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SAVE_LABEL)
            },
        )

        // Enable daily reminder: switch becomes checked and Reminder time becomes clickable.
        NonogramE2eHarness
            .waitForObject(
                instrumentation,
                device,
                By.text(NonogramE2eHarness.DAILY_REMINDER_SWITCH_LABEL),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Daily puzzle reminder switch did not toggle ON",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isSwitchChecked(instrumentation, NonogramE2eHarness.DAILY_REMINDER_SWITCH_LABEL) ==
                    true
            },
        )

        // Open TimePicker and tap Cancel: dismisses picker and returns to reminder dialog.
        NonogramE2eHarness
            .waitForObject(
                instrumentation,
                device,
                By.text(NonogramE2eHarness.REMINDER_TIME_LABEL),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Time picker dialog did not open when reminder is enabled",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SAVE_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.CANCEL_LABEL)
            },
        )
        assertTrue(
            "Failed to click Cancel on time picker",
            NonogramE2eHarness.clickButtonInWindowContaining(
                instrumentation,
                device,
                NonogramE2eHarness.SAVE_LABEL,
                NonogramE2eHarness.CANCEL_LABEL,
            ),
        )
        assertTrue(
            "Time picker did not close after Cancel",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SAVE_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.DEFAULT_REMINDER_TIME)
            },
        )

        // Re-open TimePicker and tap Save: commits cleanly and returns to reminder dialog.
        NonogramE2eHarness
            .waitForObject(
                instrumentation,
                device,
                By.text(NonogramE2eHarness.REMINDER_TIME_LABEL),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Time picker dialog did not reopen",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SAVE_LABEL)
            },
        )
        assertTrue(
            "Failed to click Save on time picker",
            NonogramE2eHarness.clickButtonInWindowContaining(
                instrumentation,
                device,
                NonogramE2eHarness.CANCEL_LABEL,
                NonogramE2eHarness.SAVE_LABEL,
            ),
        )
        assertTrue(
            "Time picker did not close after Save",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.SAVE_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.DONE_LABEL)
            },
        )

        // Dismiss via Done, reopen, and verify enabled state persisted.
        dismissReminderDialog()
        openReminderDialog(packageName)
        assertTrue(
            "Enabled reminder toggle did not persist after closing and reopening dialog",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isSwitchChecked(instrumentation, NonogramE2eHarness.DAILY_REMINDER_SWITCH_LABEL) ==
                    true
            },
        )

        // Toggle OFF, dismiss via Done, reopen, and verify disabled state persisted.
        NonogramE2eHarness
            .waitForObject(
                instrumentation,
                device,
                By.text(NonogramE2eHarness.DAILY_REMINDER_SWITCH_LABEL),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )!!
            .click()
        assertTrue(
            "Daily puzzle reminder switch did not toggle OFF",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isSwitchChecked(instrumentation, NonogramE2eHarness.DAILY_REMINDER_SWITCH_LABEL) ==
                    false
            },
        )
        dismissReminderDialog()
        openReminderDialog(packageName)
        assertTrue(
            "Disabled reminder toggle did not persist after closing and reopening dialog",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.isSwitchChecked(instrumentation, NonogramE2eHarness.DAILY_REMINDER_SWITCH_LABEL) ==
                    false
            },
        )
        dismissReminderDialog()
        assertEquals(packageName, device.currentPackageName)
    }

    private fun openReminderDialog(packageName: String) {
        val bell =
            NonogramE2eHarness.waitForObject(
                instrumentation,
                device,
                By.pkg(packageName).desc(NonogramE2eHarness.REMINDER_TITLE),
                NonogramE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Daily reminder bell button missing from top bar", bell)
        bell!!.click()
        assertTrue(
            "Daily reminder dialog did not open",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.REMINDER_TITLE) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.DONE_LABEL)
            },
        )
    }

    private fun dismissReminderDialog() {
        assertTrue(
            "Failed to click Done in reminder dialog",
            NonogramE2eHarness.clickButtonInWindowContaining(
                instrumentation,
                device,
                NonogramE2eHarness.REMINDER_TITLE,
                NonogramE2eHarness.DONE_LABEL,
            ),
        )
        assertTrue(
            "Daily reminder dialog did not dismiss after Done",
            NonogramE2eHarness.pollUntil(NonogramE2eHarness.CONTENT_TIMEOUT_MS) {
                !NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.DONE_LABEL) &&
                    NonogramE2eHarness.hasExactText(instrumentation, NonogramE2eHarness.MARK_MODE_FILL)
            },
        )
    }
}
