package com.vayunmathur.games.wordmaker.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.wordmaker.platform.WordMakerViewModel
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.DAILY_CHALLENGE_TITLE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.DIFFICULTY_EASY
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.DIFFICULTY_HARD
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.DIFFICULTY_HEADING
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.DIFFICULTY_MEDIUM
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.HINT_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.HINT_DIALOG_TITLE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.LETTER_PREFIX
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.LEVEL_1_TITLE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.MODE_CASUAL
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.MODE_COMPETITIVE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.MODE_DAILY
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.NEXT_LEVEL_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SCORE_PREFIX
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SHUFFLE_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.START_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.YES_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.filledBoardCellCount
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.isControlEnabled
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.launchFreshOnLevel1
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.pollUntil
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.relaunchPreservingState
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.selectMode
import com.vayunmathur.library.util.DailyChallengeStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * E2E coverage for game-mode switching (Casual / Competitive / Daily),
 * Competitive difficulty selection + persistence + timed board + timeout outcome,
 * and Daily Challenge status bar, streak display, shuffle, hint isolation, and round-trip.
 */
@RunWith(AndroidJUnit4::class)
class ModesAndDailyE2eTest {
    @Test
    fun competitiveLobby_difficultySelection_updatesTimeLimitsAndPersists() {
        val session = launchFreshOnLevel1()
        val device = session.device

        selectMode(device, LEVEL_1_TITLE, MODE_COMPETITIVE)

        assertNotNull(
            "Competitive lobby Score: 0 never appeared",
            device.wait(Until.findObject(By.text(SCORE_ZERO)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Difficulty heading never appeared",
            device.wait(Until.findObject(By.text(DIFFICULTY_HEADING)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "default Medium time limit never appeared",
            device.wait(Until.findObject(By.text(TIME_LIMIT_MEDIUM)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Start button never appeared",
            device.wait(Until.findObject(By.text(START_BUTTON)), CONTENT_TIMEOUT_MS),
        )

        // Medium -> Easy (120 seconds per level).
        device.wait(Until.findObject(By.text(DIFFICULTY_MEDIUM)), CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text(DIFFICULTY_EASY)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Easy time limit (120 seconds) never appeared",
            device.wait(Until.findObject(By.text(TIME_LIMIT_EASY)), CONTENT_TIMEOUT_MS),
        )

        // Easy -> Hard (20 seconds per level).
        device.wait(Until.findObject(By.text(DIFFICULTY_EASY)), CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text(DIFFICULTY_HARD)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Hard time limit (20 seconds) never appeared",
            device.wait(Until.findObject(By.text(TIME_LIMIT_HARD)), CONTENT_TIMEOUT_MS),
        )

        // Relaunch without clearing state -> Competitive mode and Hard difficulty persist.
        relaunchPreservingState(session)
        assertNotNull(
            "Competitive lobby did not persist across relaunch",
            device.wait(Until.findObject(By.text(DIFFICULTY_HEADING)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Hard difficulty time limit did not persist across relaunch",
            device.wait(Until.findObject(By.text(TIME_LIMIT_HARD)), CONTENT_TIMEOUT_MS),
        )

        // Hard -> Medium (45 seconds per level).
        device.wait(Until.findObject(By.text(DIFFICULTY_HARD)), CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text(DIFFICULTY_MEDIUM)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Medium time limit (45 seconds) did not return",
            device.wait(Until.findObject(By.text(TIME_LIMIT_MEDIUM)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun competitivePlay_boardChromeNoHint_andSwitchBackToCasualPreservesLevel() {
        val session = launchFreshOnLevel1()
        val device = session.device

        selectMode(device, LEVEL_1_TITLE, MODE_COMPETITIVE)
        val start = device.wait(Until.findObject(By.text(START_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Start button never appeared in Competitive lobby", start)
        start!!.click()

        // Competitive board shows wheel Shuffle, Score, countdown timer, wheel tiles, and NO Hint button.
        assertNotNull(
            "Competitive board Shuffle button never appeared",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Competitive status bar score never appeared",
            device.wait(Until.findObject(By.textStartsWith(SCORE_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Competitive countdown timer never appeared",
            device.wait(Until.findObject(By.text(TIMER_PATTERN)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Competitive board should display generated wheel tiles",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObjects(By.descStartsWith(LETTER_PREFIX)).size >= 5 },
        )
        assertNull(
            "Hint button must be hidden in Competitive mode",
            device.findObject(By.desc(HINT_DESC)),
        )

        // Shuffle works on the competitive board without crashing or leaving.
        device.findObject(By.desc(SHUFFLE_DESC))!!.click()
        assertNotNull(
            "Shuffle disappeared after tapping on competitive board",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )

        // Switch back to Casual -> restores Level 1 with A, C, T and Hint button.
        selectMode(device, MODE_COMPETITIVE, MODE_CASUAL)
        assertNotNull(
            "Level 1 header did not return after switching back to Casual",
            device.wait(Until.findObject(By.text(LEVEL_1_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Hint button did not return in Casual mode",
            device.wait(Until.findObject(By.desc(HINT_DESC)), CONTENT_TIMEOUT_MS),
        )
        for (letter in LEVEL_1_LETTERS) {
            assertNotNull(
                "Casual Level 1 tile Letter $letter missing after mode switch",
                device.wait(Until.findObject(By.desc("$LETTER_PREFIX$letter")), CONTENT_TIMEOUT_MS),
            )
        }
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun competitiveHard_timeout_returnsToLobbyWithResultAndNextLevelButton() {
        val session = launchFreshOnLevel1()
        val device = session.device

        selectMode(device, LEVEL_1_TITLE, MODE_COMPETITIVE)
        device.wait(Until.findObject(By.text(DIFFICULTY_MEDIUM)), CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text(DIFFICULTY_HARD)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Hard time limit never appeared",
            device.wait(Until.findObject(By.text(TIME_LIMIT_HARD)), CONTENT_TIMEOUT_MS),
        )

        device.wait(Until.findObject(By.text(START_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Hard competitive board never appeared",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )

        // Hard timer is 20s; on expiry, the app returns to the lobby with timeout delta and Next Level.
        assertNotNull(
            "Competitive timeout message never appeared after Hard 20s timer elapsed",
            device.wait(Until.findObject(By.text(HARD_TIMEOUT_RESULT)), HARD_TIMEOUT_WAIT_MS),
        )
        assertNotNull(
            "Score should remain clamped at Score: 0 after timeout from 0",
            device.wait(Until.findObject(By.text(SCORE_ZERO)), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Lobby button should become Next Level after a completed competitive round",
            device.wait(Until.findObject(By.text(NEXT_LEVEL_BUTTON)), SHORT_TIMEOUT_MS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun dailyChallenge_entryShuffleHint_andModeRoundTrip() {
        val session = launchFreshOnLevel1()
        val device = session.device

        selectMode(device, LEVEL_1_TITLE, MODE_DAILY)

        assertNotNull(
            "Daily Challenge heading never appeared",
            device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "initial 0 day streak label never appeared",
            device.wait(Until.findObject(By.text(STREAK_ZERO)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Daily mode Shuffle button never appeared",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Daily board should render generated wheel tiles",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObjects(By.descStartsWith(LETTER_PREFIX)).size >= 5 },
        )

        // Shuffle and Hint work on the Daily board.
        device.findObject(By.desc(SHUFFLE_DESC))!!.click()
        val hint = device.wait(Until.findObject(By.desc(HINT_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Hint button never appeared on Daily board", hint)
        hint!!.click()
        assertNotNull(
            "Hint confirmation dialog never appeared on Daily board",
            device.wait(Until.findObject(By.text(HINT_DIALOG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text(YES_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Hint button did not enter cooldown on Daily board",
            pollUntil(SHORT_TIMEOUT_MS) { !isControlEnabled(device.findObject(By.desc(HINT_DESC))) },
        )

        // Returning to Casual Level 1 must not inherit the Daily hint reveal.
        selectMode(device, MODE_DAILY, MODE_CASUAL)
        assertNotNull(
            "Level 1 did not return after switching from Daily to Casual",
            device.wait(Until.findObject(By.text(LEVEL_1_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(
            "Daily hint must not leak onto Casual Level 1 board",
            0,
            filledBoardCellCount(device, LEVEL_1_LETTERS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun dailyChallenge_completedStreakDisplay() {
        val session = launchFreshOnLevel1()
        val device = session.device

        // Seed today's daily completion via the SUT's own DailyChallengeStore.
        runBlocking {
            val dailyStore = DailyChallengeStore(session.targetContext, WordMakerViewModel.DAILY_KEY_PREFIX)
            dailyStore.recordDayCompleted(dailyStore.todayEpochDay())
        }

        selectMode(device, LEVEL_1_TITLE, MODE_DAILY)
        assertNotNull(
            "Daily Challenge heading never appeared",
            device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "1 day streak label never appeared after recording today's daily completion",
            device.wait(Until.findObject(By.text(STREAK_ONE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    private companion object {
        private val LEVEL_1_LETTERS = listOf("A", "C", "T")
        private val TIMER_PATTERN: Pattern = Pattern.compile("\\d+:\\d{2}")
        private const val SCORE_ZERO = "Score: 0"
        private const val TIME_LIMIT_EASY = "120 seconds per level"
        private const val TIME_LIMIT_MEDIUM = "45 seconds per level"
        private const val TIME_LIMIT_HARD = "20 seconds per level"
        private const val HARD_TIMEOUT_RESULT = "Time's up! -30 points"
        private const val HARD_TIMEOUT_WAIT_MS = 32_000L
        private const val STREAK_ZERO = "0 day streak"
        private const val STREAK_ONE = "1 day streak"
    }
}
