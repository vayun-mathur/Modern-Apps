package com.vayunmathur.games.unblockjam.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.BOARD_RESTART
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.BOARD_UNDO
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DAILY_CHALLENGE_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DAILY_REMINDER_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DEFAULT_REMINDER_TIME_TEXT
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DESC_BADGES
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DIALOG_CANCEL
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DIALOG_DONE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DIALOG_SAVE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.EFFECT_TIMEOUT_MS
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.GAME_CENTER_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.ORIGINAL_PACK_NAME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.PACK_SELECT_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.REMINDERS_SECTION
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.RESTART_DIALOG_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.SETTING_DAILY_REMINDER
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.SETTING_DAILY_REMINDER_HINT
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.SETTING_REMINDER_TIME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.SHORT_ABSENCE_MS
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.dialogConfirmRestartButton
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.dismissAchievementToastsIfPresent
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.isControlEnabled
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.launchCleanApp
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.nextLevelButton
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.openDailySelector
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.openLevel
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.openPack
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.previousLevelButton
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.readMoveCount
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.readPuzzleNumber
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.relaunchPreservingState
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.scrollToFindText
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.slideAnyMovableBlock
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.solveOriginalPackPuzzle1
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.topBarBackButton
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.waitUntil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage of Daily Challenge gameplay and boundaries, Game Center
 * stats/achievements before and after winning a level, and Daily Reminder
 * settings (toggle, time picker Cancel & Save, persistence across relaunch).
 */
@RunWith(AndroidJUnit4::class)
class DailyStatsAndSettingsE2eTest {
    @Test
    fun dailyChallenge_playSlideUndoRestartAndBoundaryNavigation() {
        val session = launchCleanApp()
        val device = session.device

        openDailySelector(device)
        for (level in 1..5) {
            assertNotNull("daily level tile $level missing", device.findObject(By.text("$level")))
        }

        openLevel(device, 1)
        assertEquals(1, readPuzzleNumber(device))
        assertEquals(0, readMoveCount(device))

        assertTrue("could not slide any movable block on daily puzzle 1", slideAnyMovableBlock(session))
        assertTrue(
            "move count should increment after sliding a daily block",
            waitUntil(EFFECT_TIMEOUT_MS) { (readMoveCount(device) ?: 0) >= 1 },
        )

        // Restart dialog Cancel keeps move; Confirm resets back to 0.
        device.findObject(By.text(BOARD_RESTART))!!.click()
        assertNotNull(
            "Restart dialog did not open on daily board",
            device.wait(Until.findObject(By.text(RESTART_DIALOG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        device.findObject(By.text(DIALOG_CANCEL))!!.click()
        assertTrue(
            "Cancel on daily Restart dialog did not preserve move",
            waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(RESTART_DIALOG_TITLE)) == null && (readMoveCount(device) ?: 0) >= 1
            },
        )

        device.findObject(By.text(BOARD_RESTART))!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(RESTART_DIALOG_TITLE)), CONTENT_TIMEOUT_MS))
        dialogConfirmRestartButton(device)!!.click()
        assertTrue(
            "Confirming Restart on daily board did not reset moves to 0",
            waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(RESTART_DIALOG_TITLE)) == null && readMoveCount(device) == 0
            },
        )

        // Slide again and Undo back to 0.
        assertTrue("could not slide a daily block before Undo", slideAnyMovableBlock(session))
        assertTrue(waitUntil(EFFECT_TIMEOUT_MS) { (readMoveCount(device) ?: 0) >= 1 })
        device.findObject(By.text(BOARD_UNDO))!!.click()
        assertTrue(
            "Undo on daily board did not revert moves to 0",
            waitUntil(EFFECT_TIMEOUT_MS) { readMoveCount(device) == 0 },
        )

        // Return to Daily Challenge grid and check upper boundary on puzzle 5.
        topBarBackButton(device)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS))
        openLevel(device, 5)
        assertEquals(5, readPuzzleNumber(device))
        assertFalse("next-level arrow must disable on final daily puzzle 5", isControlEnabled(nextLevelButton(device)))
        assertTrue("previous-level arrow must enable on daily puzzle 5", isControlEnabled(previousLevelButton(device)))

        previousLevelButton(device)!!.click()
        assertTrue(
            "previous-level arrow on daily puzzle 5 did not step to puzzle 4",
            waitUntil(EFFECT_TIMEOUT_MS) { readPuzzleNumber(device) == 4 },
        )
        assertTrue("next-level arrow should re-enable on daily puzzle 4", isControlEnabled(nextLevelButton(device)))

        topBarBackButton(device)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS))
        topBarBackButton(device)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS))
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun gameCenter_displaysAchievements_andUpdatesProgressAfterSolvingPuzzle() {
        val session = launchCleanApp()
        val device = session.device

        // Open Game Center from Pack Select on a fresh profile.
        device.findObject(By.desc(DESC_BADGES))!!.click()
        assertNotNull(
            "Game Center screen never appeared",
            device.wait(Until.findObject(By.text(GAME_CENTER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "First Breakout achievement missing",
            device.wait(Until.findObject(By.text("First Breakout")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Pack Master achievement missing",
            scrollToFindText(device, "Pack Master"),
        )
        assertNotNull(
            "Pack Master initial progress should be 0 / 250",
            scrollToFindText(device, "0 / 250"),
        )

        topBarBackButton(device)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS))

        // Solve Original Pack puzzle 1 optimally to unlock First Breakout & Perfectionist.
        openPack(device, ORIGINAL_PACK_NAME)
        openLevel(device, 1)
        solveOriginalPackPuzzle1(session)
        assertNotNull(
            "best score did not finish persisting after solving puzzle 1",
            device.wait(Until.findObject(By.text("Best 2 \u00B7 Par 2")), CONTENT_TIMEOUT_MS),
        )
        dismissAchievementToastsIfPresent(device)

        // Navigate back to Pack Select and re-open Game Center.
        device.pressBack()
        assertNotNull(device.wait(Until.findObject(By.text("Puzzle Select")), CONTENT_TIMEOUT_MS))
        device.pressBack()
        assertNotNull(device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS))
        dismissAchievementToastsIfPresent(device)

        device.findObject(By.desc(DESC_BADGES))!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(GAME_CENTER_TITLE)), CONTENT_TIMEOUT_MS))
        // Unlocked achievements sort to the top of Game Center.
        assertNotNull(
            "First Breakout should appear at top of Game Center after first win",
            device.wait(Until.findObject(By.text("First Breakout")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Perfectionist should appear at top of Game Center after optimal win",
            device.wait(Until.findObject(By.text("Perfectionist")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Pack Master progress should advance to 1 / 250 after solving puzzle 1",
            scrollToFindText(device, "1 / 250"),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun dailyReminderDialog_toggleTimePickerCancelSave_andPersistAcrossRelaunch() {
        val session = launchCleanApp()
        val device = session.device

        // Open Daily Reminder settings dialog from top-bar bell.
        device.findObject(By.desc(DAILY_REMINDER_TITLE))!!.click()
        assertNotNull(
            "Daily reminder dialog title never appeared",
            device.wait(Until.findObject(By.text(DAILY_REMINDER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(device.findObject(By.text(REMINDERS_SECTION)))
        assertNotNull(device.findObject(By.text(SETTING_DAILY_REMINDER)))
        assertNotNull(device.findObject(By.text(SETTING_DAILY_REMINDER_HINT)))
        assertNotNull(device.findObject(By.text(SETTING_REMINDER_TIME)))
        assertNotNull(device.findObject(By.text(DEFAULT_REMINDER_TIME_TEXT)))

        // With reminder disabled, tapping Reminder time must not open the time picker.
        device.findObject(By.text(SETTING_REMINDER_TIME))!!.click()
        assertNull(
            "time picker should not open while daily reminder is disabled",
            device.wait(Until.findObject(By.text(DIALOG_SAVE)), SHORT_ABSENCE_MS),
        )

        // Toggle reminder ON.
        device.findObject(By.text(SETTING_DAILY_REMINDER))!!.click()
        assertTrue(
            "reminder toggle did not flip to checked",
            waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.checkable(true))?.isChecked == true
            },
        )

        // Open time picker and tap Cancel.
        device.findObject(By.text(SETTING_REMINDER_TIME))!!.click()
        assertNotNull(
            "time picker Save button never appeared after enabling reminder",
            device.wait(Until.findObject(By.text(DIALOG_SAVE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("time picker Cancel button missing", device.findObject(By.text(DIALOG_CANCEL)))
        device.findObject(By.text(DIALOG_CANCEL))!!.click()
        assertTrue(
            "time picker did not dismiss on Cancel",
            waitUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.text(DIALOG_SAVE)) == null },
        )
        assertNotNull(device.findObject(By.text(DEFAULT_REMINDER_TIME_TEXT)))

        // Re-open time picker and tap Save.
        device.findObject(By.text(SETTING_REMINDER_TIME))!!.click()
        val saveButton = device.wait(Until.findObject(By.text(DIALOG_SAVE)), CONTENT_TIMEOUT_MS)
        assertNotNull("time picker did not re-open", saveButton)
        saveButton!!.click()
        assertTrue(
            "time picker did not dismiss on Save",
            waitUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.text(DIALOG_SAVE)) == null },
        )

        // Close dialog via Done.
        device.findObject(By.text(DIALOG_DONE))!!.click()
        assertTrue(
            "Daily reminder dialog did not dismiss on Done",
            waitUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.text(SETTING_DAILY_REMINDER)) == null },
        )

        // Relaunch app preserving state and verify reminder stayed enabled.
        relaunchPreservingState(session)
        device.findObject(By.desc(DAILY_REMINDER_TITLE))!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(SETTING_DAILY_REMINDER)), CONTENT_TIMEOUT_MS))
        assertTrue(
            "enabled reminder state did not persist across relaunch",
            waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.checkable(true))?.isChecked == true
            },
        )

        // Toggle reminder back OFF and close via Done.
        device.findObject(By.text(SETTING_DAILY_REMINDER))!!.click()
        assertTrue(
            "reminder toggle did not flip back to unchecked",
            waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.checkable(true))?.isChecked == false
            },
        )
        device.findObject(By.text(DIALOG_DONE))!!.click()
        assertTrue(
            "Daily reminder dialog did not close after toggling off",
            waitUntil(EFFECT_TIMEOUT_MS) { device.findObject(By.text(SETTING_DAILY_REMINDER)) == null },
        )
        assertEquals(session.packageName, device.currentPackageName)
    }
}
