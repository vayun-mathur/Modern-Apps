package com.vayunmathur.games.wordmaker.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.games.wordmaker.data.CrosswordData
import com.vayunmathur.games.wordmaker.platform.WordGameActions
import com.vayunmathur.games.wordmaker.platform.WordGameUiState
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An accepted bonus word must be recorded when it is submitted, not when its
 * 800 ms flight to the bonus button lands: the flight is cosmetic, and tying
 * the record to it loses the word whenever the board is left, the mode is
 * switched, or the level advances before (or while) it flies - the same
 * final-second loss the solution-word credit was moved to submit time for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class BonusCreditOnSubmitTest {
    @get:Rule val rule = createComposeRule()

    @Test fun bonusWordIsCreditedOnSubmitNotWhenItsFlightLands() {
        val credited = mutableListOf<String>()
        val actions = object : WordGameActions {
            override fun isInDictionary(word: String): Boolean = word == "COD"
            override suspend fun addBonusWord(word: String): Int {
                credited += word
                return credited.size
            }
        }
        val state = WordGameUiState(
            // Solutions CAT and DOG; the wheel holds A,C,D,G,O,T, so COD is a
            // spellable dictionary word that is not a solution: a bonus word.
            crosswordData = CrosswordData.fromString("CAT\n...\nDOG")!!,
            tapToSpell = true,
        )
        rule.setContent {
            DynamicTheme { WordGameScreen(state = state, actions = actions, onOpenGameCenter = {}, onOpenSettings = {}) }
        }
        rule.onNodeWithText("C").performClick()
        rule.onNodeWithText("O").performClick()
        rule.onNodeWithText("D").performClick()

        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("Submit").performClick()
        // A few frames - far less than the 800 ms flight.
        repeat(5) { rule.mainClock.advanceTimeByFrame() }
        assertEquals(listOf("COD"), credited)
    }
}
