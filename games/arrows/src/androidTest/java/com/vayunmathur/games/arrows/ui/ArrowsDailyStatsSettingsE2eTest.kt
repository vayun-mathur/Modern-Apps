package com.vayunmathur.games.arrows.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.arrows.data.ArrowsDataStore
import com.vayunmathur.games.arrows.data.GameMode
import com.vayunmathur.games.arrows.domain.ArrowsRules
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage for Daily Challenge mode, Game Center achievements/progress, Settings
 * reminder toggle + time picker dialog (Cancel & Save), and App Info settings deep link.
 */
@RunWith(AndroidJUnit4::class)
class ArrowsDailyStatsSettingsE2eTest {
    @Test
    fun dailyMode_progressIsolation_andRestartCancelConfirm() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        val casualPuzzle = ArrowsE2eHarness.casualPuzzleFor(1)
        val dailyPuzzle = ArrowsE2eHarness.dailyPuzzleFor(targetContext)

        ArrowsE2eHarness.selectMode(
            device = device,
            currentTitlePrefix = ArrowsE2eHarness.LEVEL_TITLE_PREFIX,
            targetMenuLabel = ArrowsE2eHarness.MODE_DAILY_LABEL,
        )
        assertNotNull(
            "Daily title never appeared",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.MODE_DAILY_LABEL)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        // Dismiss one-time redirector hint if visible so the full status row stays unobstructed.
        device.findObject(By.text(ArrowsE2eHarness.GOT_IT_BUTTON))?.click()

        assertTrue(
            "Daily arrows did not finish loading",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.arrowDescriptions(device).size == dailyPuzzle.pieces.size
            },
        )

        // Clear one arrow on Daily and verify Restart -> Cancel keeps Daily progress.
        val dailyClearable =
            ArrowsRules.clearableNow(ArrowsE2eHarness.freshState(dailyPuzzle, mode = GameMode.DAILY)).first()
        val dailyClearedDesc = ArrowsE2eHarness.arrowDescription(dailyClearable, dailyPuzzle.cols)
        ArrowsE2eHarness.tapArrowAndWaitCleared(device, dailyClearable, dailyPuzzle.cols)

        requireNotNull(
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_BUTTON)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        ) { "Restart button missing on Daily board" }.click()
        assertNotNull(
            "Restart confirm dialog missing on Daily board",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        requireNotNull(
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.CANCEL_BUTTON)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        ) { "Cancel button missing in Daily restart dialog" }.click()
        assertTrue(
            "Daily restart dialog did not dismiss on Cancel",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)) == null
            },
        )
        assertNull("Cancel must keep Daily cleared arrow removed", device.findObject(By.desc(dailyClearedDesc)))

        // Switch to Levels: Level 1 must be untouched (isolated from Daily progress).
        ArrowsE2eHarness.selectMode(
            device = device,
            currentTitlePrefix = ArrowsE2eHarness.MODE_DAILY_LABEL,
            targetMenuLabel = ArrowsE2eHarness.MODE_LEVELS_LABEL,
        )
        assertNotNull(
            "Level 1 never appeared when switching back from Daily",
            device.wait(Until.findObject(By.text("Level 1")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Level 1 should still have all ${casualPuzzle.pieces.size} arrows",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.arrowDescriptions(device).size == casualPuzzle.pieces.size
            },
        )

        // Switch back to Daily: Daily progress must still be present, then Confirm Restart resets it.
        ArrowsE2eHarness.selectMode(
            device = device,
            currentTitlePrefix = ArrowsE2eHarness.LEVEL_TITLE_PREFIX,
            targetMenuLabel = ArrowsE2eHarness.MODE_DAILY_LABEL,
        )
        assertTrue(
            "Daily progress was lost across mode round-trip",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.arrowDescriptions(device).size == dailyPuzzle.pieces.size - 1 &&
                    device.findObject(By.desc(dailyClearedDesc)) == null
            },
        )

        requireNotNull(
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_BUTTON)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        ) { "Restart button missing on Daily board" }.click()
        assertNotNull(
            "Restart dialog did not appear on Daily board",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        requireNotNull(device.findObjects(By.text(ArrowsE2eHarness.RESTART_BUTTON)).lastOrNull()) {
            "Confirm Restart button missing in Daily dialog"
        }.click()
        assertTrue(
            "Confirming Restart did not restore Daily board",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.arrowDescriptions(device).size == dailyPuzzle.pieces.size &&
                    ArrowsE2eHarness.heartsDescription(device) == "3 hearts left"
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun dailyMode_solveBoard_showsComeBackTomorrow_noNextLevel_andUpdatesStreak() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        val dailyPuzzle = ArrowsE2eHarness.dailyPuzzleFor(targetContext)
        ArrowsE2eHarness.selectMode(
            device = device,
            currentTitlePrefix = ArrowsE2eHarness.LEVEL_TITLE_PREFIX,
            targetMenuLabel = ArrowsE2eHarness.MODE_DAILY_LABEL,
        )
        assertNotNull(
            "0 day streak should show before completing Daily",
            device.wait(Until.findObject(By.text("0 day streak")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        device.findObject(By.text(ArrowsE2eHarness.GOT_IT_BUTTON))?.click()

        ArrowsE2eHarness.solveBoard(device, dailyPuzzle)

        assertNotNull(
            "Board Cleared! never appeared on Daily win",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.BOARD_CLEARED)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Come back tomorrow note never appeared on Daily win",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.DAILY_COME_BACK_TOMORROW)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNull(
            "Next Level button must not appear on cleared Daily board",
            device.findObject(By.text(ArrowsE2eHarness.NEXT_LEVEL_BUTTON)),
        )
        assertTrue(
            "Daily streak did not advance to 1 day streak after clearing today's board",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.CONTENT_TIMEOUT_MS) {
                ArrowsE2eHarness.dismissAchievementBanners(device)
                device.findObject(By.text("1 day streak")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun gameCenter_opensFromTopBar_displaysAchievementsAndProgressAfterClear() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        ArrowsE2eHarness.resetAppState(targetContext)
        // Use Level 3 so its clear key (-3) is distinct from Level 1 / Level 11 tests.
        ArrowsE2eHarness.seedCasualLevel(targetContext, 3)
        val clearedBefore = runBlocking { ArrowsDataStore(targetContext).boardsCleared.first() }

        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = false,
                expectTitlePrefix = "Level 3",
            )

        // Open Game Center from top-bar trophy icon and verify achievements render.
        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.BADGES_DESC)
        assertNotNull(
            "Game Center screen never appeared",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.GAME_CENTER_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "All Clear achievement missing in Game Center",
            device.wait(Until.findObject(By.text("All Clear")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Not A Scratch achievement missing in Game Center",
            device.wait(Until.findObject(By.text("Not A Scratch")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Back returns to Level 3 board.
        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.BACK_DESC)
        assertNotNull(
            "Level 3 board did not return after leaving Game Center",
            device.wait(Until.findObject(By.text("Level 3")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Solve Level 3 flawlessly to unlock All Clear + Not A Scratch and increment Traffic Control.
        ArrowsE2eHarness.solveBoard(device, ArrowsE2eHarness.casualPuzzleFor(3))
        assertNotNull(
            "Board Cleared! never appeared on Level 3",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.BOARD_CLEARED)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "boardsCleared counter did not persist after clearing Level 3",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                runBlocking { ArrowsDataStore(targetContext).boardsCleared.first() } >= clearedBefore + 1
            },
        )
        val clearedNow = runBlocking { ArrowsDataStore(targetContext).boardsCleared.first() }

        ArrowsE2eHarness.clickTopBarAction(
            device,
            ArrowsE2eHarness.BADGES_DESC,
            expected = By.text(ArrowsE2eHarness.GAME_CENTER_TITLE),
        )
        assertNotNull(
            "Game Center screen did not reopen after clearing Level 3",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.GAME_CENTER_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "All Clear achievement missing after board clear",
            device.wait(Until.findObject(By.text("All Clear")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Not A Scratch achievement missing after flawless clear",
            device.wait(Until.findObject(By.text("Not A Scratch")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Traffic Control achievement missing in Game Center",
            ArrowsE2eHarness.findTextOrScroll(device, "Traffic Control"),
        )
        val expectedProgressLabel = if (clearedNow >= 10) "Completed!" else "$clearedNow / 10"
        assertNotNull(
            "Expected Traffic Control progress '$expectedProgressLabel' in Game Center",
            ArrowsE2eHarness.findTextOrScroll(device, expectedProgressLabel),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_dailyReminderToggleAndTimePicker_cancelAndSave_persistsState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = instrumentation.targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.SETTINGS_DESC)
        assertNotNull(
            "Settings screen never appeared",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.SETTINGS_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Reminders section missing",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.REMINDERS_SECTION)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Daily puzzle reminder hint missing",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.DAILY_REMINDER_HINT)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Default reminder time 20:00 missing",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.DEFAULT_REMINDER_TIME)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // With reminder OFF, Reminder time row is disabled and tapping it must not open a dialog.
        val reminderSwitch = ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.DAILY_REMINDER_LABEL)
        assertFalse("daily reminder should default to unchecked", reminderSwitch.isChecked)
        requireNotNull(
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.REMINDER_TIME_LABEL)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        ) { "Reminder time row missing" }.click()
        assertNull(
            "time picker dialog must not open while daily reminder is disabled",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.SAVE_BUTTON)), ArrowsE2eHarness.SHORT_TIMEOUT_MS),
        )

        // Enable reminder, open Reminder time dialog, test Cancel, then reopen and test Save.
        reminderSwitch.click()
        assertTrue(
            "daily reminder toggle did not flip to checked",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.DAILY_REMINDER_LABEL).isChecked
            },
        )

        requireNotNull(
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.REMINDER_TIME_LABEL)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        ) { "Reminder time row missing after enabling reminder" }.click()
        assertNotNull(
            "time picker Save button never appeared",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.SAVE_BUTTON)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        requireNotNull(
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.CANCEL_BUTTON)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        ) { "time picker Cancel button missing" }.click()
        assertTrue(
            "time picker dialog did not close on Cancel",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(ArrowsE2eHarness.SAVE_BUTTON)) == null
            },
        )
        assertNotNull(
            "default time 20:00 should stay intact after Cancel",
            device.findObject(By.text(ArrowsE2eHarness.DEFAULT_REMINDER_TIME)),
        )

        // Reopen time picker and confirm with Save.
        requireNotNull(
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.REMINDER_TIME_LABEL)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        ) { "Reminder time row missing" }.click()
        requireNotNull(
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.SAVE_BUTTON)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        ) { "time picker Save button missing on reopen" }.click()
        assertTrue(
            "time picker dialog did not close on Save",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(ArrowsE2eHarness.SAVE_BUTTON)) == null
            },
        )

        // Navigate back and reopen Settings to confirm reminder enabled state persisted.
        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.BACK_DESC)
        assertNotNull(
            "did not return to Level 1 after Settings Back",
            device.wait(Until.findObject(By.text("Level 1")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.SETTINGS_DESC)
        assertTrue(
            "daily reminder checked state did not persist across navigation",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.DAILY_REMINDER_LABEL).isChecked
            },
        )

        // Turn reminder back off cleanly.
        ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.DAILY_REMINDER_LABEL).click()
        assertTrue(
            "daily reminder toggle did not flip back to unchecked",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                !ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.DAILY_REMINDER_LABEL).isChecked
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settingsDeepLink_applicationPreferencesIntent_opensSettingsAndBackReturnsToGame() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val packageName =
            ArrowsE2eHarness.launchApplicationPreferences(
                device = device,
                targetContext = instrumentation.targetContext,
                uiAutomation = instrumentation.uiAutomation,
            )

        assertNotNull(
            "APPLICATION_PREFERENCES deep link did not open Settings",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.SETTINGS_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Show blocked routes missing on deep-linked Settings screen",
            device.wait(
                Until.findObject(By.textContains(ArrowsE2eHarness.SHOW_ROUTES_LABEL)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.BACK_DESC)
        assertNotNull(
            "Back from deep-linked Settings did not return to Level 1 board",
            device.wait(Until.findObject(By.text("Level 1")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
