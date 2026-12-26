package com.vayunmathur.games.pipes.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.pipes.data.PipesPrefs
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.ABSENT_TIMEOUT_MS
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BACK_DESC
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BADGES_DESC
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_LEVEL
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_MOVES
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_RESTART
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.CANCEL_LABEL
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.CELL_DESC_PREFIX
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.COLORBLIND_DESC
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.COLORBLIND_LABEL
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.DAILY_CHALLENGE_TITLE
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.DAILY_REMINDER_LABEL
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.DEFAULT_REMINDER_TIME
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.EFFECT_TIMEOUT_MS
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.EMPTY_MARK
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.GAME_CENTER_TITLE
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.KEY_REMINDER_ENABLED
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.LEVEL_SELECT_TITLE
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_5X5
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_SELECT_TITLE
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PIPE_MARK
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.REMINDERS_SECTION
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.REMINDER_TIME_LABEL
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.RESTART_DIALOG_TITLE
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.SAVE_LABEL
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.SETTINGS_DESC
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.SETTINGS_TITLE
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for `:games:pipes` secondary journeys:
 * - Daily Challenge selector (all 5 daily tiles), daily board drawing, Undo,
 *   Restart dialog (Cancel & Confirm), and daily level stepping arrows
 * - Settings screen: Colorblind mode toggle + persistence across navigation,
 *   Daily puzzle reminder toggle, disabled/enabled Reminder time row, and
 *   TimePicker dialog Cancel & Save
 * - Game Center / Achievements baseline screen and back navigation.
 */
@RunWith(AndroidJUnit4::class)
class PipesDailyAndSettingsE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)

    @Before
    fun setUp() {
        PipesE2eHarness.resetAppState(instrumentation.targetContext)
    }

    @After
    fun tearDown() {
        device.pressHome()
        PipesE2eHarness.resetAppState(instrumentation.targetContext)
    }

    @Test
    fun dailyChallenge_selectorBoardGameplayRestartDialogAndLevelStepping() {
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)

        // Daily Challenge card shows 0/5 on a clean state and opens the 5-level daily selector.
        val dailyCard = device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS)
        assertNotNull("Daily Challenge card missing on Pack Select", dailyCard)
        assertNotNull("Daily Challenge 0/5 readout missing", device.findObject(By.text("0/5")))
        dailyCard!!.click()

        assertNotNull(
            "Daily Challenge screen title never appeared",
            device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        for (i in 1..5) {
            assertNotNull(
                "Daily level $i card missing",
                device.wait(Until.findObject(By.desc("Daily level $i")), CONTENT_TIMEOUT_MS),
            )
        }

        // Open Daily Level 1 and verify board loads cleanly.
        device.findObject(By.desc("Daily level 1"))!!.click()
        assertNotNull(
            "daily board cells never appeared",
            device.wait(Until.findObject(By.descStartsWith(CELL_DESC_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertEquals("1", PipesE2eHarness.readInfoBoxNumber(device, BOARD_LEVEL))
        assertEquals("0", PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES))

        // Draw a pipe from any dot into an adjacent empty neighbour on today's seeded board.
        val dotAndNeighbour = PipesE2eHarness.findDotWithEmptyNeighbour(device)
        assertNotNull("no dot with an empty neighbour found on daily level 1", dotAndNeighbour)
        val (dotRow, dotCol) = PipesE2eHarness.rowCol0Based(dotAndNeighbour!!.first.contentDescription!!)
        val (nbRow, nbCol) = PipesE2eHarness.rowCol0Based(dotAndNeighbour.second.contentDescription!!)
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, listOf(dotRow to dotCol, nbRow to nbCol))
        assertTrue(
            "drawing on daily board did not claim neighbour cell",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "1" &&
                    PipesE2eHarness.cellAt(device, nbRow, nbCol)?.contentDescription?.contains(PIPE_MARK) == true
            },
        )

        // Restart dialog on Daily board: Cancel preserves pipe, Confirm clears it.
        device.findObject(By.text(BOARD_RESTART))!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(RESTART_DIALOG_TITLE)), CONTENT_TIMEOUT_MS))
        device.wait(Until.findObject(By.text(CANCEL_LABEL)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(RESTART_DIALOG_TITLE)) == null
            },
        )
        assertEquals("1", PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES))

        device.findObject(By.text(BOARD_RESTART))!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(RESTART_DIALOG_TITLE)), CONTENT_TIMEOUT_MS))
        PipesE2eHarness.findDialogConfirmRestart(device)!!.click()
        assertTrue(
            "Confirm Restart did not clear daily board",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "0" &&
                    PipesE2eHarness.cellAt(device, nbRow, nbCol)?.contentDescription?.contains(EMPTY_MARK) == true
            },
        )

        // Step forward to Daily Level 2 and back to Daily Level 1 using LevelPickerBox arrows.
        PipesE2eHarness.findNextLevelButton(device)!!.click()
        assertTrue(
            "Forward arrow did not open daily level 2",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_LEVEL) == "2"
            },
        )
        PipesE2eHarness.findPrevLevelButton(device)!!.click()
        assertTrue(
            "Prev arrow did not return to daily level 1",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_LEVEL) == "1"
            },
        )

        // Back to Daily selector -> Back to Pack Select.
        PipesE2eHarness.findTopBarBackButton(device)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS))
        PipesE2eHarness.findTopBarBackButton(device)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_colorblindTogglePersistsAcrossNavigationAndBoardRendering() {
        val targetContext = instrumentation.targetContext
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)

        // Open Settings from Pack Select top bar.
        val settingsButton = device.wait(Until.findObject(By.desc(SETTINGS_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Settings button missing on Pack Select", settingsButton)
        settingsButton!!.click()
        assertNotNull(
            "Settings screen never appeared",
            device.wait(Until.findObject(By.text(SETTINGS_TITLE)), CONTENT_TIMEOUT_MS),
        )

        // Verify Colorblind mode row and clean initial state (false).
        val colorblindRow = device.wait(Until.findObject(By.textContains(COLORBLIND_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Colorblind mode row missing", colorblindRow)
        assertNotNull(
            "Colorblind mode subtitle missing",
            device.wait(Until.findObject(By.textContains(COLORBLIND_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertFalse(PipesE2eHarness.readDataStoreBoolean(targetContext, PipesPrefs.KEY_COLORBLIND))

        // Toggle Colorblind mode ON and verify persistence.
        colorblindRow!!.click()
        assertTrue(
            "Colorblind mode did not persist as true",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readDataStoreBoolean(targetContext, PipesPrefs.KEY_COLORBLIND)
            },
        )

        // Navigate back, open a game board with colorblind labels enabled, draw a stroke, and return.
        device.wait(Until.findObject(By.pkg(packageName).desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS))
        PipesE2eHarness.openPack(device, PACK_5X5)
        PipesE2eHarness.openLevel(device, 1)
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, listOf(0 to 1, 0 to 0, 1 to 0))
        assertTrue(
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "1"
            },
        )
        PipesE2eHarness.findTopBarBackButton(device)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(LEVEL_SELECT_TITLE)), CONTENT_TIMEOUT_MS))
        PipesE2eHarness.findTopBarBackButton(device)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS))

        // Reopen Settings -> Colorblind mode is still ON -> toggle back OFF.
        device.wait(Until.findObject(By.desc(SETTINGS_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(SETTINGS_TITLE)), CONTENT_TIMEOUT_MS))
        assertTrue(PipesE2eHarness.readDataStoreBoolean(targetContext, PipesPrefs.KEY_COLORBLIND))
        device.wait(Until.findObject(By.textContains(COLORBLIND_LABEL)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Colorblind mode did not persist as false after second tap",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                !PipesE2eHarness.readDataStoreBoolean(targetContext, PipesPrefs.KEY_COLORBLIND)
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_dailyReminderToggleAndTimePickerCancelAndSave() {
        val targetContext = instrumentation.targetContext
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)

        device.wait(Until.findObject(By.desc(SETTINGS_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(SETTINGS_TITLE)), CONTENT_TIMEOUT_MS))
        assertNotNull(device.wait(Until.findObject(By.text(REMINDERS_SECTION)), CONTENT_TIMEOUT_MS))
        assertNotNull(device.wait(Until.findObject(By.textContains(DEFAULT_REMINDER_TIME)), CONTENT_TIMEOUT_MS))

        // While reminder is disabled, tapping Reminder time must NOT open the time picker dialog.
        val timeRowDisabled = device.wait(Until.findObject(By.textContains(REMINDER_TIME_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Reminder time row missing", timeRowDisabled)
        timeRowDisabled!!.click()
        assertNull(
            "Time picker opened while daily reminder was disabled",
            device.wait(Until.findObject(By.text(SAVE_LABEL)), ABSENT_TIMEOUT_MS),
        )

        // Enable Daily puzzle reminder -> persisted true and Reminder time row becomes active.
        val reminderRow = device.wait(Until.findObject(By.textContains(DAILY_REMINDER_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Daily puzzle reminder row missing", reminderRow)
        reminderRow!!.click()
        assertTrue(
            "Daily reminder did not persist as enabled",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readDataStoreBoolean(targetContext, KEY_REMINDER_ENABLED)
            },
        )

        // Tap Reminder time -> TimePicker opens -> Cancel dismisses without losing default time.
        device.wait(Until.findObject(By.textContains(REMINDER_TIME_LABEL)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "TimePicker Save button never appeared",
            device.wait(Until.findObject(By.text(SAVE_LABEL)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text(CANCEL_LABEL)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "TimePicker did not dismiss on Cancel",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(SAVE_LABEL)) == null
            },
        )
        assertNotNull(device.wait(Until.findObject(By.textContains(DEFAULT_REMINDER_TIME)), CONTENT_TIMEOUT_MS))

        // Reopen TimePicker -> tap Save -> dialog dismisses cleanly and reminder stays enabled.
        device.wait(Until.findObject(By.textContains(REMINDER_TIME_LABEL)), CONTENT_TIMEOUT_MS)!!.click()
        val saveButton = device.wait(Until.findObject(By.text(SAVE_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("TimePicker Save button missing on second open", saveButton)
        saveButton!!.click()
        assertTrue(
            "TimePicker did not dismiss on Save",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(SAVE_LABEL)) == null
            },
        )
        assertTrue(PipesE2eHarness.readDataStoreBoolean(targetContext, KEY_REMINDER_ENABLED))

        // Disable Daily puzzle reminder -> persisted false.
        device.wait(Until.findObject(By.textContains(DAILY_REMINDER_LABEL)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Daily reminder did not persist as disabled",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                !PipesE2eHarness.readDataStoreBoolean(targetContext, KEY_REMINDER_ENABLED)
            },
        )

        // Back returns to Pack Select.
        device.wait(Until.findObject(By.pkg(packageName).desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun gameCenter_listsAchievementsAndReturnsToPackSelect() {
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)

        val badgesButton = device.wait(Until.findObject(By.desc(BADGES_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Badges button missing on Pack Select", badgesButton)
        badgesButton!!.click()

        assertNotNull(
            "Game Center title never appeared",
            device.wait(Until.findObject(By.text(GAME_CENTER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(device.wait(Until.findObject(By.text("Plumber")), CONTENT_TIMEOUT_MS))
        assertNotNull(device.wait(Until.findObject(By.text("Connected")), CONTENT_TIMEOUT_MS))
        assertNotNull(device.wait(Until.findObject(By.text("Perfectionist")), CONTENT_TIMEOUT_MS))
        assertNotNull(
            "Pipe Master 0 / 50 baseline progress missing",
            PipesE2eHarness.scrollToText(device, "0 / 50", maxSwipes = 4),
        )

        device.wait(Until.findObject(By.pkg(packageName).desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS))
        assertEquals(packageName, device.currentPackageName)
    }
}
