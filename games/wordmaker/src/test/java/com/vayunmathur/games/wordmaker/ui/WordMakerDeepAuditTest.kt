package com.vayunmathur.games.wordmaker.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.games.wordmaker.data.CrosswordData
import com.vayunmathur.games.wordmaker.data.Difficulty
import com.vayunmathur.games.wordmaker.data.GameMode
import com.vayunmathur.games.wordmaker.platform.CompetitiveLobbyActions
import com.vayunmathur.games.wordmaker.platform.CompetitiveLobbyUiState
import com.vayunmathur.games.wordmaker.platform.CompetitiveResult
import com.vayunmathur.games.wordmaker.platform.WordGameActions
import com.vayunmathur.games.wordmaker.platform.WordGameUiState
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertTrue

/** Covers tablet side-by-side layout, TalkBack live regions/headings, and async definition loading. */
@RunWith(RobolectricTestRunner::class)
class WordMakerDeepAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private val board = checkNotNull(CrosswordData.fromString("CAT\n C \n T "))

    @Config(qualifiers = "w1024dp-h768dp")
    @Test
    fun expandedTabletPlacesBoardAndWheelSideBySide() {
        rule.setContent {
            DynamicTheme {
                WordGameScreen(
                    state =
                        WordGameUiState(
                            crosswordData = board,
                            currentLevel = 1,
                            foundWords = setOf("CAT"),
                        ),
                    actions = WordGameActions.Noop,
                    onOpenGameCenter = {},
                    onOpenSettings = {},
                )
            }
        }
        val boardCell = rule.onAllNodesWithText("C")[0].fetchSemanticsNode().boundsInRoot
        val shuffleButton = rule.onNodeWithContentDescription("Shuffle").fetchSemanticsNode().boundsInRoot
        assertTrue(
            boardCell.right < shuffleButton.left,
            "Expected side-by-side layout on Expanded tablet: board right=${boardCell.right}, shuffle left=${shuffleButton.left}",
        )
    }

    @Config(qualifiers = "w411dp-h891dp")
    @Test
    fun wordSubmissionAndLevelCompletionExposePoliteLiveRegions() {
        rule.setContent {
            DynamicTheme {
                WordGameScreen(
                    state =
                        WordGameUiState(
                            crosswordData = board,
                            currentLevel = 1,
                            tapToSpell = true,
                        ),
                    actions = WordGameActions.Noop,
                    onOpenGameCenter = {},
                    onOpenSettings = {},
                )
            }
        }
        rule.onNodeWithText("C").performClick()
        rule.onNodeWithText("A").performClick()
        rule.onNodeWithText("T").performClick()
        rule.onNodeWithContentDescription("Submit").performClick()
        rule.waitForIdle()
        rule
            .onNodeWithContentDescription("CAT found")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Config(qualifiers = "w411dp-h891dp")
    @Test
    fun casualWinAnnouncesLevelCompleteViaLiveRegion() {
        rule.setContent {
            DynamicTheme {
                WordGameScreen(
                    state =
                        WordGameUiState(
                            crosswordData = board,
                            currentLevel = 3,
                            foundWords = board.solutionWords,
                        ),
                    actions = WordGameActions.Noop,
                    onOpenGameCenter = {},
                    onOpenSettings = {},
                )
            }
        }
        rule
            .onNodeWithContentDescription("Level 3 complete")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Config(qualifiers = "w411dp-h891dp")
    @Test
    fun competitiveLobbyMarksHeadingsAndResultLiveRegion() {
        rule.setContent {
            DynamicTheme {
                CompetitiveLobbyScreen(
                    state =
                        CompetitiveLobbyUiState(
                            gameMode = GameMode.COMPETITIVE,
                            difficulty = Difficulty.MEDIUM,
                            score = 120,
                            result = CompetitiveResult(won = true, delta = 25),
                        ),
                    actions = CompetitiveLobbyActions.Noop,
                    onOpenGameCenter = {},
                    onOpenSettings = {},
                )
            }
        }
        rule
            .onNodeWithText("Score: 120")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule
            .onNodeWithText("Difficulty")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule
            .onNodeWithText("Solved! +25 points")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Config(qualifiers = "w411dp-h891dp")
    @Test
    fun asyncLoadDefinitionOpensDialogWhenFoundCellClicked() {
        var loadedWord: String? = null
        val actions =
            object : WordGameActions {
                override suspend fun loadDefinition(word: String): List<String> {
                    loadedWord = word
                    return listOf("A furry feline")
                }
            }
        rule.setContent {
            DynamicTheme {
                WordGameScreen(
                    state =
                        WordGameUiState(
                            crosswordData = board,
                            foundWords = setOf("CAT"),
                        ),
                    actions = actions,
                    onOpenGameCenter = {},
                    onOpenSettings = {},
                )
            }
        }
        rule.onAllNodesWithText("C")[0].performClick()
        rule.onNodeWithText("A furry feline").assertIsDisplayed()
        assertTrue(loadedWord == "CAT")
    }
}
