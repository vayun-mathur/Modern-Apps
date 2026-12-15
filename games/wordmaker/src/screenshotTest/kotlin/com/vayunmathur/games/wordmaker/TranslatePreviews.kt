package com.vayunmathur.games.wordmaker

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.wordmaker.data.CrosswordData
import com.vayunmathur.games.wordmaker.data.Difficulty
import com.vayunmathur.games.wordmaker.data.GameMode
import com.vayunmathur.games.wordmaker.data.WheelSpacing
import com.vayunmathur.games.wordmaker.platform.CompetitiveLobbyActions
import com.vayunmathur.games.wordmaker.platform.CompetitiveLobbyUiState
import com.vayunmathur.games.wordmaker.platform.CompetitiveResult
import com.vayunmathur.games.wordmaker.platform.SettingsActions
import com.vayunmathur.games.wordmaker.platform.SettingsUiState
import com.vayunmathur.games.wordmaker.platform.WordGameActions
import com.vayunmathur.games.wordmaker.platform.WordGameUiState
import com.vayunmathur.games.wordmaker.ui.CompetitiveLobbyScreen
import com.vayunmathur.games.wordmaker.ui.SettingsScreen
import com.vayunmathur.games.wordmaker.ui.WordGameScreen
import com.vayunmathur.games.wordmaker.ui.WordMakerLoadError
import com.vayunmathur.games.wordmaker.ui.WordMakerLoadingScaffold
import com.vayunmathur.games.wordmaker.ui.dialogs.BonusWordsDialog
import com.vayunmathur.games.wordmaker.ui.dialogs.DefinitionDialog
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DynamicTheme

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private const val FIXED_DAILY_DAY = 20_000L

private fun translateCrossword(vararg rows: String): CrosswordData =
    checkNotNull(CrosswordData.fromString(rows.joinToString("\n"))) { "Invalid preview crossword" }

private val TRANSLATE_LEVEL_101 =
    translateCrossword(
        "...FIVE.",
        ".F.I.E..",
        "RIFE.R.R",
        ".R.R.IVY",
        "VERY.F.E",
        ".....Y..",
    )

private val TRANSLATE_LEVEL_333 =
    translateCrossword(
        "....BOOM.",
        ".M..O..O.",
        "BOOTY.TOO",
        ".O....O..",
        ".TOMBOY..",
        "...O.....",
        "TOMB.BOOT",
    )

private val SAMPLE_BONUS_WORDS = setOf("FIR", "IRE", "REV", "VIE")

private val SAMPLE_PUZZLE_STATE =
    WordGameUiState(
        crosswordData = TRANSLATE_LEVEL_101,
        currentLevel = 101,
        foundWords = setOf("FIVE", "RIFE", "IVY"),
        bonusWords = SAMPLE_BONUS_WORDS,
        revealedHints = setOf(4 to 0),
    )

/**
 * Translator context previews (`group = "translate"`) for `:games:wordmaker`.
 *
 * Covers every visible UI string not already captured in [MetadataPreviews] so
 * `metadata_data/photos/games-wordmaker/strings.json` gives translators an exact
 * red-box highlight for each string without polluting F-Droid store listings.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-settings-default", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90SettingsDefault() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        tapToSpell = false,
                        wheelSpacing = WheelSpacing.DEFAULT,
                    ),
                actions = SettingsActions.Noop,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-settings-wide", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SettingsWide() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        tapToSpell = true,
                        wheelSpacing = WheelSpacing.WIDE,
                    ),
                actions = SettingsActions.Noop,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-settings-wider", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92SettingsWider() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        tapToSpell = false,
                        wheelSpacing = WheelSpacing.WIDER,
                    ),
                actions = SettingsActions.Noop,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-settings-widest", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93SettingsWidest() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        tapToSpell = true,
                        wheelSpacing = WheelSpacing.WIDEST,
                    ),
                actions = SettingsActions.Noop,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-daily-solved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94DailySolved() {
        DynamicTheme(darkTheme = true) {
            WordGameScreen(
                state =
                    WordGameUiState(
                        crosswordData = TRANSLATE_LEVEL_333,
                        currentLevel = 333,
                        foundWords = TRANSLATE_LEVEL_333.solutionWords,
                        bonusWords = setOf("BOO", "MOT", "TOM", "YOB"),
                        gameMode = GameMode.DAILY,
                        dailyDay = FIXED_DAILY_DAY,
                        dailyStreak = 5L,
                    ),
                actions = WordGameActions.Noop,
                onOpenGameCenter = {},
                onOpenSettings = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-competitive-start-easy", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95CompetitiveStartEasy() {
        DynamicTheme(darkTheme = true) {
            CompetitiveLobbyScreen(
                state =
                    CompetitiveLobbyUiState(
                        gameMode = GameMode.COMPETITIVE,
                        difficulty = Difficulty.EASY,
                        score = 0,
                        result = null,
                    ),
                actions = CompetitiveLobbyActions.Noop,
                onOpenGameCenter = {},
                onOpenSettings = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-competitive-timeout-medium", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96CompetitiveTimeoutMedium() {
        DynamicTheme(darkTheme = true) {
            CompetitiveLobbyScreen(
                state =
                    CompetitiveLobbyUiState(
                        gameMode = GameMode.COMPETITIVE,
                        difficulty = Difficulty.MEDIUM,
                        score = 120,
                        result = CompetitiveResult(won = false, delta = -Difficulty.MEDIUM.lossDelta),
                    ),
                actions = CompetitiveLobbyActions.Noop,
                onOpenGameCenter = {},
                onOpenSettings = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-load-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97LoadError() {
        DynamicTheme(darkTheme = true) {
            WordMakerLoadError(
                message = stringResource(R.string.error_parse_level),
                gameMode = GameMode.CASUAL,
                levelNumber = 101,
                onSelectMode = {},
                onRetry = {},
                onOpenGameCenter = {},
                onOpenSettings = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98Loading() {
        DynamicTheme(darkTheme = true) {
            WordMakerLoadingScaffold(
                gameMode = GameMode.CASUAL,
                levelNumber = null,
                onSelectMode = {},
                onOpenGameCenter = {},
                onOpenSettings = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-hint-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99HintDialog() {
        DynamicTheme(darkTheme = true) {
            Box {
                WordGameScreen(
                    state = SAMPLE_PUZZLE_STATE,
                    actions = WordGameActions.Noop,
                    onOpenGameCenter = {},
                    onOpenSettings = {},
                )
                ConfirmDialog(
                    title = stringResource(R.string.hint_confirmation),
                    confirmLabel = stringResource(R.string.yes),
                    dismissLabel = stringResource(R.string.no),
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-bonus-words-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aBonusWordsDialog() {
        DynamicTheme(darkTheme = true) {
            Box {
                WordGameScreen(
                    state = SAMPLE_PUZZLE_STATE,
                    actions = WordGameActions.Noop,
                    onOpenGameCenter = {},
                    onOpenSettings = {},
                )
                BonusWordsDialog(
                    bonusWords = SAMPLE_BONUS_WORDS,
                    getDefinition = { emptyList() },
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99b-definition-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bDefinitionDialog() {
        DynamicTheme(darkTheme = true) {
            Box {
                WordGameScreen(
                    state = SAMPLE_PUZZLE_STATE,
                    actions = WordGameActions.Noop,
                    onOpenGameCenter = {},
                    onOpenSettings = {},
                )
                DefinitionDialog(
                    word = "RIFE",
                    definition = emptyList(),
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99c-tap-to-spell", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cTapToSpell() {
        DynamicTheme(darkTheme = true) {
            WordGameScreen(
                state = SAMPLE_PUZZLE_STATE.copy(tapToSpell = true),
                actions = WordGameActions.Noop,
                onOpenGameCenter = {},
                onOpenSettings = {},
                initialSelectedIndices = listOf(0, 1),
            )
        }
    }
}
