package com.vayunmathur.games.arrows

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.arrows.data.ArrowsGameState
import com.vayunmathur.games.arrows.data.ArrowsPuzzle
import com.vayunmathur.games.arrows.data.DAILY_ARROWS
import com.vayunmathur.games.arrows.data.DAILY_BOARD
import com.vayunmathur.games.arrows.data.DAILY_MIRRORS
import com.vayunmathur.games.arrows.data.GameMode
import com.vayunmathur.games.arrows.data.MIRROR_FIRST_LEVEL
import com.vayunmathur.games.arrows.data.STARTING_HEARTS
import com.vayunmathur.games.arrows.data.arrowCountForLevel
import com.vayunmathur.games.arrows.data.boardSizeForLevel
import com.vayunmathur.games.arrows.data.mirrorCountForLevel
import com.vayunmathur.games.arrows.domain.ArrowsGenerator
import com.vayunmathur.games.arrows.domain.ArrowsRules
import com.vayunmathur.games.arrows.platform.ArrowsGameActions
import com.vayunmathur.games.arrows.platform.ArrowsUiState
import com.vayunmathur.games.arrows.platform.SettingsActions
import com.vayunmathur.games.arrows.platform.SettingsUiState
import com.vayunmathur.games.arrows.ui.ArrowsGameScreen
import com.vayunmathur.games.arrows.ui.SettingsScreen
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.MenuDefaults
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/** Phone-shaped, matching [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translator context previews (`group = "translate"`) covering every UI state not shown in the
 * store listing shots: win/fail states, one-time hints, generation error, restart dialog, mode
 * chooser menu, settings, and the Game Center loading scaffold.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-won-casual", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90WonCasual() {
        val puzzle = level(7)
        val game =
            ArrowsGameState(
                puzzle = puzzle,
                removed = puzzle.pieces.map { it.id }.toSet(),
                hearts = STARTING_HEARTS,
                level = 7,
                mode = GameMode.CASUAL,
            )
        Board(ArrowsUiState(game = game, mode = GameMode.CASUAL, level = 7))
    }

    @PreviewTest
    @Preview(name = "91-won-daily", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91WonDaily() {
        val (cols, rows) = DAILY_BOARD
        val puzzle =
            requireNotNull(
                ArrowsGenerator.generateSeeded(cols, rows, DAILY_ARROWS, DAILY_MIRRORS, seed = 20260824L),
            )
        val game =
            ArrowsGameState(
                puzzle = puzzle,
                removed = puzzle.pieces.map { it.id }.toSet(),
                hearts = 2,
                level = 1,
                mode = GameMode.DAILY,
            )
        Board(
            ArrowsUiState(
                game = game,
                mode = GameMode.DAILY,
                level = 1,
                dailyStreak = 4,
                dailyDone = true,
            ),
        )
    }

    @PreviewTest
    @Preview(name = "92-out-of-hearts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92OutOfHearts() {
        val puzzle = level(7)
        val game = game(puzzle, level = 7, cleared = 2, hearts = 0, blocked = true)
        Board(ArrowsUiState(game = game, mode = GameMode.CASUAL, level = 7))
    }

    @PreviewTest
    @Preview(name = "93-hints", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93Hints() {
        val puzzle = level(MIRROR_FIRST_LEVEL)
        val game =
            game(
                puzzle = puzzle,
                level = MIRROR_FIRST_LEVEL,
                cleared = 1,
                hearts = STARTING_HEARTS - 1,
                blocked = true,
            )
        Board(
            ArrowsUiState(
                game = game,
                mode = GameMode.CASUAL,
                level = MIRROR_FIRST_LEVEL,
                redirectorHintSeen = false,
                showHeartHint = true,
            ),
        )
    }

    @PreviewTest
    @Preview(name = "94-generation-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94GenerationFailed() {
        Board(
            ArrowsUiState(
                game = null,
                mode = GameMode.CASUAL,
                level = 7,
                generationFailed = true,
            ),
        )
    }

    @PreviewTest
    @Preview(name = "95-restart-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95RestartDialog() {
        val puzzle = level(7)
        val game = game(puzzle, level = 7, cleared = 3)
        DynamicTheme(darkTheme = true) {
            ArrowsGameScreen(
                state = ArrowsUiState(game = game, mode = GameMode.CASUAL, level = 7),
                actions = ArrowsGameActions.Noop,
                onOpenSettings = {},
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
    @Preview(name = "96-mode-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96ModeMenu() {
        val puzzle = level(7)
        val game = game(puzzle, level = 7, cleared = 3)
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ArrowsGameScreen(
                    state = ArrowsUiState(game = game, mode = GameMode.CASUAL, level = 7),
                    actions = ArrowsGameActions.Noop,
                    onOpenSettings = {},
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
    @Preview(name = "97-settings", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97Settings() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        showRoutes = true,
                        reminderEnabled = true,
                        reminderHour = 20,
                        reminderMinute = 0,
                    ),
                actions = SettingsActions.Noop,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-game-center", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98GameCenter() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.title_game_center),
                onNavigateBack = {},
                isRefreshing = true,
                refreshEnabled = false,
            ) {}
        }
    }

    @Composable
    private fun Board(state: ArrowsUiState) {
        DynamicTheme(darkTheme = true) {
            ArrowsGameScreen(
                state = state,
                actions = ArrowsGameActions.Noop,
                onOpenSettings = {},
                onOpenGameCenter = {},
            )
        }
    }

    private fun level(level: Int): ArrowsPuzzle {
        val (cols, rows) = boardSizeForLevel(level)
        return requireNotNull(
            ArrowsGenerator.generateSeeded(
                cols = cols,
                rows = rows,
                targetPieces = arrowCountForLevel(level),
                mirrorCount = mirrorCountForLevel(level),
                seed = level.toLong(),
            ),
        ) { "no board for level $level" }
    }

    private fun game(
        puzzle: ArrowsPuzzle,
        level: Int,
        cleared: Int,
        mode: GameMode = GameMode.CASUAL,
        hearts: Int = STARTING_HEARTS,
        blocked: Boolean = false,
    ): ArrowsGameState {
        val order = ArrowsRules.solve(puzzle).orEmpty()
        val state =
            ArrowsGameState(
                puzzle = puzzle,
                removed = order.take(cleared).toSet(),
                hearts = hearts,
                level = level,
                mode = mode,
            )
        if (!blocked) return state
        val stuck = state.remaining.firstOrNull { ArrowsRules.isBlocked(state, it) } ?: return state
        return state.copy(blockedId = stuck.id)
    }
}
