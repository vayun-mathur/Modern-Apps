package com.vayunmathur.games.nonogram

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.nonogram.data.DAILY_SIZE
import com.vayunmathur.games.nonogram.data.GameMode
import com.vayunmathur.games.nonogram.data.MarkMode
import com.vayunmathur.games.nonogram.data.NonogramGameState
import com.vayunmathur.games.nonogram.data.NonogramPuzzle
import com.vayunmathur.games.nonogram.data.STARTING_HEARTS
import com.vayunmathur.games.nonogram.data.sizeForLevel
import com.vayunmathur.games.nonogram.domain.NonogramClues
import com.vayunmathur.games.nonogram.domain.NonogramGenerator
import com.vayunmathur.games.nonogram.platform.NonogramGameActions
import com.vayunmathur.games.nonogram.platform.NonogramUiState
import com.vayunmathur.games.nonogram.platform.SettingsActions
import com.vayunmathur.games.nonogram.platform.SettingsUiState
import com.vayunmathur.games.nonogram.ui.NonogramGameScreen
import com.vayunmathur.games.nonogram.ui.components.BoardZoom
import com.vayunmathur.games.nonogram.ui.components.NonogramBoard
import com.vayunmathur.games.nonogram.ui.dialogs.DailyReminderDialog
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.MenuDefaults
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.GameTopBarActions

/** Phone-shaped viewport matching [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translator context previews (`group = "translate"`) covering every UI state not shown in the
 * store listing shots: solved daily, out-of-hearts, cross-mode hint, generation error, restart
 * confirmation dialog, mode chooser menu, daily reminder dialog, and zoomed board reset-zoom target.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-daily-solved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90DailySolved() {
        val puzzle = requireNotNull(NonogramGenerator.generateSeeded(DAILY_SIZE, seed = 20260824L))
        val game =
            NonogramGameState(
                puzzle = puzzle,
                filled = puzzle.solution.indices.filter { puzzle.solution[it] }.toSet(),
                crossed = emptySet(),
                revealedBlanks = emptySet(),
                hearts = STARTING_HEARTS,
                mode = GameMode.DAILY,
                level = 1,
            )
        Board(derivedState(game, streak = 6, dailyDone = true))
    }

    @PreviewTest
    @Preview(name = "91-out-of-hearts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91OutOfHearts() {
        val puzzle = level(12)
        val correct = puzzle.solution.indices.filter { puzzle.solution[it] }
        val blanks = puzzle.solution.indices.filter { !puzzle.solution[it] }
        val game =
            NonogramGameState(
                puzzle = puzzle,
                filled = correct.take(correct.size / 3).toSet(),
                crossed = blanks.drop(STARTING_HEARTS).take(blanks.size / 4).toSet(),
                revealedBlanks = blanks.take(STARTING_HEARTS).toSet(),
                hearts = 0,
                mode = GameMode.CASUAL,
                level = 12,
            )
        Board(derivedState(game))
    }

    @PreviewTest
    @Preview(name = "92-cross-hint", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92CrossHint() {
        val puzzle = level(6)
        val game =
            NonogramGameState(
                puzzle = puzzle,
                filled = emptySet(),
                crossed = emptySet(),
                revealedBlanks = emptySet(),
                hearts = STARTING_HEARTS,
                mode = GameMode.CASUAL,
                level = 6,
            )
        Board(derivedState(game, markMode = MarkMode.CROSS))
    }

    @PreviewTest
    @Preview(name = "93-generation-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93GenerationFailed() {
        Board(
            NonogramUiState(
                game = null,
                mode = GameMode.CASUAL,
                level = 12,
                generationFailed = true,
            ),
        )
    }

    @PreviewTest
    @Preview(name = "94-restart-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94RestartDialog() {
        val puzzle = level(12)
        val correct = puzzle.solution.indices.filter { puzzle.solution[it] }
        val game =
            NonogramGameState(
                puzzle = puzzle,
                filled = correct.take(correct.size / 2).toSet(),
                crossed = emptySet(),
                revealedBlanks = emptySet(),
                hearts = STARTING_HEARTS,
                mode = GameMode.CASUAL,
                level = 12,
            )
        DynamicTheme(darkTheme = true) {
            NonogramGameScreen(
                state = derivedState(game, canUndo = true),
                actions = NonogramGameActions.Noop,
                onOpenReminders = {},
                onOpenGameCenter = {},
            )
            ConfirmDialog(
                title = stringResource(R.string.confirm_restart_title),
                message = stringResource(R.string.confirm_restart_message),
                confirmLabel = stringResource(R.string.restart),
                dismissLabel = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-mode-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95ModeMenu() {
        val puzzle = level(12)
        val correct = puzzle.solution.indices.filter { puzzle.solution[it] }
        val game =
            NonogramGameState(
                puzzle = puzzle,
                filled = correct.take(correct.size / 2).toSet(),
                crossed = emptySet(),
                revealedBlanks = emptySet(),
                hearts = STARTING_HEARTS,
                mode = GameMode.CASUAL,
                level = 12,
            )
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                NonogramGameScreen(
                    state = derivedState(game, canUndo = true),
                    actions = NonogramGameActions.Noop,
                    onOpenReminders = {},
                    onOpenGameCenter = {},
                )
                Surface(
                    shape = MenuDefaults.shape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = MenuDefaults.TonalElevation,
                    shadowElevation = MenuDefaults.ShadowElevation,
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 64.dp)
                            .width(180.dp),
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        SelectableDropdownMenuItem(
                            selected = true,
                            onClick = {},
                            text = { Text(stringResource(R.string.mode_casual)) },
                            selectedLeadingIcon = { IconCheck() },
                        )
                        SelectableDropdownMenuItem(
                            selected = false,
                            onClick = {},
                            text = { Text(stringResource(R.string.mode_daily)) },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-daily-reminder-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96DailyReminderDialog() {
        DynamicTheme(darkTheme = true) {
            DailyReminderDialog(
                state =
                    SettingsUiState(
                        reminderEnabled = true,
                        reminderHour = 20,
                        reminderMinute = 0,
                    ),
                actions = SettingsActions.Noop,
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-zoomed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97Zoomed() {
        val puzzle = level(25)
        val correct = puzzle.solution.indices.filter { puzzle.solution[it] }
        val derived =
            NonogramClues.withAutoCrosses(
                NonogramGameState(
                    puzzle = puzzle,
                    filled = correct.take(correct.size / 4).toSet(),
                    crossed = emptySet(),
                    revealedBlanks = emptySet(),
                    hearts = STARTING_HEARTS,
                    mode = GameMode.CASUAL,
                    level = 25,
                ),
            )
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.level_title, 25),
                alignment = AppBarAlignment.Center,
                actions = {
                    GameTopBarActions(
                        onOpenGameCenter = {},
                    )
                },
            ) { padding ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    contentAlignment = Alignment.Center,
                ) {
                    NonogramBoard(
                        game = derived,
                        actions = NonogramGameActions.Noop,
                        modifier = Modifier.fillMaxWidth(),
                        initialZoom = BoardZoom(scale = 2f),
                    )
                }
            }
        }
    }

    @Composable
    private fun Board(state: NonogramUiState) {
        DynamicTheme(darkTheme = true) {
            NonogramGameScreen(
                state = state,
                actions = NonogramGameActions.Noop,
                onOpenReminders = {},
                onOpenGameCenter = {},
            )
        }
    }

    private fun derivedState(
        game: NonogramGameState,
        markMode: MarkMode = MarkMode.FILL,
        streak: Long = 0,
        dailyDone: Boolean = false,
        canUndo: Boolean = false,
    ): NonogramUiState {
        val derived = NonogramClues.withAutoCrosses(game)
        return NonogramUiState(
            game = derived,
            mode = derived.mode,
            markMode = markMode,
            level = derived.level,
            dailyStreak = streak,
            dailyDone = dailyDone,
            canUndo = canUndo,
        )
    }

    private fun level(level: Int): NonogramPuzzle =
        requireNotNull(NonogramGenerator.generateSeeded(sizeForLevel(level), level.toLong())) {
            "no puzzle for level $level"
        }
}
