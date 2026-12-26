package com.vayunmathur.games.wordmaker.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.wordmaker.data.LevelDataStore
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.ACHIEVEMENT_UNLOCKED_TITLE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.BACK_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.BADGES_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.CANCEL_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.DIFFICULTY_HEADING
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.GAME_CENTER_TITLE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.LETTER_PREFIX
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.LEVEL_1_TITLE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.MODE_COMPETITIVE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.NEXT_LEVEL_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SAVE_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SETTINGS_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SETTINGS_TITLE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SHUFFLE_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.dismissAchievementToastIfShown
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.hasContentDescription
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.isSwitchChecked
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.launchFreshOnLevel1
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.pollUntil
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.relaunchPreservingState
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.selectMode
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.swipeWord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for Game Center (stats/achievements) and Settings
 * (Tap to Spell, Letter Wheel Spacing, Daily puzzle reminder & time picker,
 * persistence across relaunch, and top-bar navigation from both Board and Competitive Lobby).
 */
@RunWith(AndroidJUnit4::class)
class StatsAndSettingsE2eTest {

    @Test
    fun gameCenter_listsAchievements_andReflectsLevelAndBonusProgress() {
        val session = launchFreshOnLevel1()
        val device = session.device
        val inst = session.instrumentation

        val bonusBefore = runBlocking { LevelDataStore(session.targetContext).totalBonusWords.first() }

        // Open Game Center from the board top bar and verify bundled achievement cards.
        device.wait(Until.findObject(By.desc(BADGES_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Game Center screen title never appeared",
            device.wait(Until.findObject(By.text(GAME_CENTER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "First Steps achievement never appeared in Game Center",
            device.wait(Until.findObject(By.text(ACHIEVEMENT_FIRST_STEPS)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "First Steps description never appeared in Game Center",
            device.wait(Until.findObject(By.text(ACHIEVEMENT_FIRST_STEPS_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Bonus Hunter achievement never appeared in Game Center",
            device.wait(Until.findObject(By.text(ACHIEVEMENT_BONUS_HUNTER)), CONTENT_TIMEOUT_MS),
        )

        // Return to Level 1, find bonus word TAC, and solve Level 1 (CAT + ACT).
        device.wait(Until.findObject(By.desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Level 1 did not return after leaving Game Center",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )

        swipeWord(device, "TAC")
        assertTrue(
            "bonus word TAC was not credited",
            pollUntil(CONTENT_TIMEOUT_MS) { hasContentDescription(inst, "TAC added to bonus words") },
        )
        swipeWord(device, "CAT")
        assertTrue(
            "CAT was not credited",
            pollUntil(CONTENT_TIMEOUT_MS) { hasContentDescription(inst, "CAT found") },
        )
        swipeWord(device, "ACT")
        assertNotNull(
            "Next Level did not appear after solving Level 1",
            device.wait(Until.findObject(By.text(NEXT_LEVEL_BUTTON)), CONTENT_TIMEOUT_MS),
        )

        // Wait briefly for the First Steps unlock notification, then dismiss if overlaid on top bar.
        device.wait(Until.findObject(By.text(ACHIEVEMENT_UNLOCKED_TITLE)), SHORT_TIMEOUT_MS)
        dismissAchievementToastIfShown(device)

        // Reopen Game Center and verify live progress on Bonus Hunter and First Steps at the top.
        device.wait(Until.findObject(By.desc(BADGES_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Game Center did not reopen after completing Level 1",
            device.wait(Until.findObject(By.text(GAME_CENTER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "First Steps achievement missing after unlock",
            device.wait(Until.findObject(By.text(ACHIEVEMENT_FIRST_STEPS)), CONTENT_TIMEOUT_MS),
        )
        val expectedBonusCount = bonusBefore + 1
        val expectedProgressText =
            if (expectedBonusCount >= BONUS_HUNTER_TARGET) {
                ACHIEVEMENT_COMPLETED_LABEL
            } else {
                "$expectedBonusCount / $BONUS_HUNTER_TARGET"
            }
        assertNotNull(
            "Bonus Hunter progress '$expectedProgressText' never appeared in Game Center",
            device.wait(Until.findObject(By.text(expectedProgressText)), CONTENT_TIMEOUT_MS),
        )

        device.wait(Until.findObject(By.desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "board did not return after closing Game Center",
            device.wait(Until.findObject(By.text(NEXT_LEVEL_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun settings_tapToSpellWheelSpacingAndReminders_persistAndNavigate() {
        val session = launchFreshOnLevel1()
        val device = session.device
        val inst = session.instrumentation

        // Open Settings from the board top bar.
        device.wait(Until.findObject(By.desc(SETTINGS_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Settings title never appeared",
            device.wait(Until.findObject(By.text(SETTINGS_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Tap to Spell row never appeared",
            device.wait(Until.findObject(By.text(TAP_TO_SPELL_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Tap to Spell subtitle never appeared",
            device.wait(Until.findObject(By.text(TAP_TO_SPELL_SUBTITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Letter Wheel Spacing row never appeared",
            device.wait(Until.findObject(By.text(WHEEL_SPACING_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Default wheel spacing value never appeared",
            device.wait(Until.findObject(By.text(SPACING_DEFAULT)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Reminders section never appeared",
            device.wait(Until.findObject(By.text(REMINDERS_SECTION)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Daily puzzle reminder row never appeared",
            device.wait(Until.findObject(By.text(DAILY_REMINDER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Default reminder time 20:00 never appeared",
            device.wait(Until.findObject(By.text(DEFAULT_REMINDER_TIME)), CONTENT_TIMEOUT_MS),
        )

        // 1. Toggle Tap to Spell on.
        assertEquals(false, isSwitchChecked(inst, TAP_TO_SPELL_TITLE))
        device.findObject(By.text(TAP_TO_SPELL_TITLE))!!.click()
        assertTrue(
            "Tap to Spell switch did not become checked",
            pollUntil(SHORT_TIMEOUT_MS) { isSwitchChecked(inst, TAP_TO_SPELL_TITLE) == true },
        )

        // 2. Change Letter Wheel Spacing: Default -> Widest.
        device.findObject(By.text(WHEEL_SPACING_TITLE))!!.click()
        assertNotNull(
            "Wide spacing option never appeared",
            device.wait(Until.findObject(By.text(SPACING_WIDE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Wider spacing option never appeared",
            device.wait(Until.findObject(By.text(SPACING_WIDER)), CONTENT_TIMEOUT_MS),
        )
        val widest = device.wait(Until.findObject(By.text(SPACING_WIDEST)), CONTENT_TIMEOUT_MS)
        assertNotNull("Widest spacing option never appeared", widest)
        widest!!.click()
        assertNotNull(
            "Letter Wheel Spacing did not update to Widest",
            device.wait(Until.findObject(By.text(SPACING_WIDEST)), SHORT_TIMEOUT_MS),
        )

        // 3. Toggle Daily puzzle reminder on, open Reminder time picker, Cancel, then toggle off.
        assertEquals(false, isSwitchChecked(inst, DAILY_REMINDER_TITLE))
        device.findObject(By.text(DAILY_REMINDER_TITLE))!!.click()
        assertTrue(
            "Daily puzzle reminder switch did not become checked",
            pollUntil(SHORT_TIMEOUT_MS) { isSwitchChecked(inst, DAILY_REMINDER_TITLE) == true },
        )
        device.wait(Until.findObject(By.text(REMINDER_TIME_TITLE)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Reminder time picker Save button never appeared",
            device.wait(Until.findObject(By.text(SAVE_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        val cancel = device.wait(Until.findObject(By.text(CANCEL_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Reminder time picker Cancel button never appeared", cancel)
        cancel!!.click()
        assertTrue(
            "Reminder time picker did not dismiss after Cancel",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(SAVE_BUTTON)) == null },
        )
        device.findObject(By.text(DAILY_REMINDER_TITLE))!!.click()
        assertTrue(
            "Daily puzzle reminder switch did not turn back off",
            pollUntil(SHORT_TIMEOUT_MS) { isSwitchChecked(inst, DAILY_REMINDER_TITLE) == false },
        )

        // 4. Navigate back to board -> Widest wheel still renders Shuffle + all 3 tiles cleanly.
        device.wait(Until.findObject(By.desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Level 1 header did not return after leaving Settings",
            device.wait(Until.findObject(By.text(LEVEL_1_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Shuffle button clipped or missing at Widest wheel spacing",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )
        for (letter in listOf("A", "C", "T")) {
            assertNotNull(
                "Letter $letter tile missing at Widest wheel spacing",
                device.wait(Until.findObject(By.desc("$LETTER_PREFIX$letter")), CONTENT_TIMEOUT_MS),
            )
        }

        // 5. Relaunch without clearing state -> Tap to Spell and Widest spacing persist.
        relaunchPreservingState(session)
        assertNotNull(
            "board did not load on relaunch",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.desc(SETTINGS_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Settings did not open after relaunch",
            device.wait(Until.findObject(By.text(SETTINGS_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Tap to Spell preference did not persist across relaunch",
            pollUntil(SHORT_TIMEOUT_MS) { isSwitchChecked(inst, TAP_TO_SPELL_TITLE) == true },
        )
        assertNotNull(
            "Widest wheel spacing preference did not persist across relaunch",
            device.wait(Until.findObject(By.text(SPACING_WIDEST)), SHORT_TIMEOUT_MS),
        )

        // 6. Verify Settings and Game Center are also reachable from the Competitive Lobby route.
        device.wait(Until.findObject(By.desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        selectMode(device, LEVEL_1_TITLE, MODE_COMPETITIVE)
        assertNotNull(
            "Competitive lobby did not open",
            device.wait(Until.findObject(By.text(DIFFICULTY_HEADING)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.desc(SETTINGS_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Settings did not open from Competitive lobby",
            device.wait(Until.findObject(By.text(SETTINGS_TITLE)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Competitive lobby did not return from Settings",
            device.wait(Until.findObject(By.text(DIFFICULTY_HEADING)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.desc(BADGES_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Game Center did not open from Competitive lobby",
            device.wait(Until.findObject(By.text(GAME_CENTER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Competitive lobby did not return from Game Center",
            device.wait(Until.findObject(By.text(DIFFICULTY_HEADING)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    private companion object {
        private const val ACHIEVEMENT_FIRST_STEPS = "First Steps"
        private const val ACHIEVEMENT_FIRST_STEPS_DESC = "Solve your first level!"
        private const val ACHIEVEMENT_BONUS_HUNTER = "Bonus Hunter"
        private const val ACHIEVEMENT_COMPLETED_LABEL = "Completed!"
        private const val BONUS_HUNTER_TARGET = 50
        private const val TAP_TO_SPELL_TITLE = "Tap to Spell"
        private const val TAP_TO_SPELL_SUBTITLE = "Tap letters instead of dragging"
        private const val WHEEL_SPACING_TITLE = "Letter Wheel Spacing"
        private const val SPACING_DEFAULT = "Default"
        private const val SPACING_WIDE = "Wide"
        private const val SPACING_WIDER = "Wider"
        private const val SPACING_WIDEST = "Widest"
        private const val REMINDERS_SECTION = "Reminders"
        private const val DAILY_REMINDER_TITLE = "Daily puzzle reminder"
        private const val REMINDER_TIME_TITLE = "Reminder time"
        private const val DEFAULT_REMINDER_TIME = "20:00"
    }
}
