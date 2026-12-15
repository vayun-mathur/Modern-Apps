package com.vayunmathur.games.minesweeper

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.minesweeper.data.BoardSize
import com.vayunmathur.games.minesweeper.data.Difficulty
import com.vayunmathur.games.minesweeper.data.GameConfig
import com.vayunmathur.games.minesweeper.data.GameStats
import com.vayunmathur.games.minesweeper.data.MinesweeperGameState
import com.vayunmathur.games.minesweeper.data.TapMode
import com.vayunmathur.games.minesweeper.domain.FieldGenerator
import com.vayunmathur.games.minesweeper.domain.MinesweeperRules
import com.vayunmathur.games.minesweeper.platform.MinesweeperActions
import com.vayunmathur.games.minesweeper.platform.MinesweeperUiState
import com.vayunmathur.games.minesweeper.ui.GameBoardScreen
import com.vayunmathur.games.minesweeper.ui.HomeScreen
import com.vayunmathur.games.minesweeper.ui.dialogs.GameConfigDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import kotlin.random.Random

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Additional non-store previews covering every remaining screen, dialog, and board state so
 * `metadata_data/photos/games-minesweeper/strings.json` carries a red-box capture for every
 * translatable string in `games/minesweeper`.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-home", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90Home() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                hasActiveGame = true,
                sizeStats = sampleStats(),
                onContinue = {},
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-config-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ConfigDialog() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                hasActiveGame = true,
                sizeStats = sampleStats(),
                onContinue = {},
                onNewGame = {},
                onOpenGameCenter = {},
            )
            GameConfigDialog(
                initial = GameConfig(BoardSize.MEDIUM, Difficulty.MEDIUM),
                onStart = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-flag-mode-hint", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92FlagModeHint() {
        val config = GameConfig(BoardSize.SMALL, Difficulty.EASY)
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state =
                    MinesweeperUiState(
                        config = config,
                        game = MinesweeperGameState.empty(config),
                        tapMode = TapMode.FLAG,
                    ),
                actions = MinesweeperActions.Noop,
                onExit = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-lost", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93Lost() {
        val config = GameConfig(BoardSize.MEDIUM, Difficulty.MEDIUM)
        var game = opened(config, seed = 20260824)
        val wrongFlagCell = (0 until game.cellCount).first { !game.revealed[it] && !game.mines[it] }
        game = MinesweeperRules.toggleFlag(game, wrongFlagCell)
        val mineCell = (0 until game.cellCount).first { game.mines[it] }
        game = MinesweeperRules.reveal(game, mineCell)
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state = MinesweeperUiState(config = config, game = game),
                actions = MinesweeperActions.Noop,
                onExit = {},
                elapsedSeconds = { 64 },
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-confirm-new-field", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94ConfirmNewField() {
        val config = GameConfig(BoardSize.MEDIUM, Difficulty.MEDIUM)
        val game = opened(config, seed = 20260824)
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state = MinesweeperUiState(config = config, game = game),
                actions = MinesweeperActions.Noop,
                onExit = {},
                elapsedSeconds = { 48 },
                initialConfirmRestart = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-confirm-give-up", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95ConfirmGiveUp() {
        val config = GameConfig(BoardSize.MEDIUM, Difficulty.MEDIUM)
        val game = opened(config, seed = 20260824)
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state = MinesweeperUiState(config = config, game = game),
                actions = MinesweeperActions.Noop,
                onExit = {},
                elapsedSeconds = { 48 },
                initialConfirmGiveUp = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-overflagged", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96Overflagged() {
        val config = GameConfig(BoardSize.SMALL, Difficulty.EASY)
        var game = opened(config, seed = 42)
        val targets = (0 until game.cellCount).filter { !game.revealed[it] }.take(game.mineCount + 2)
        for (index in targets) {
            game = MinesweeperRules.toggleFlag(game, index)
        }
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state = MinesweeperUiState(config = config, game = game, tapMode = TapMode.FLAG),
                actions = MinesweeperActions.Noop,
                onExit = {},
                elapsedSeconds = { 35 },
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-game-center", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97GameCenter() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.title_game_center),
                onNavigateBack = {},
                isRefreshing = true,
                refreshEnabled = false,
            ) {}
        }
    }

    private fun sampleStats(): Map<BoardSize, GameStats> =
        mapOf(
            BoardSize.SMALL to GameStats(gamesPlayed = 12, gamesWon = 9, bestTimeSeconds = 38),
            BoardSize.MEDIUM to GameStats(gamesPlayed = 6, gamesWon = 4, bestTimeSeconds = 85),
            BoardSize.LARGE to GameStats(gamesPlayed = 2, gamesWon = 0, bestTimeSeconds = Int.MAX_VALUE),
        )

    private fun opened(
        config: GameConfig,
        seed: Int,
    ): MinesweeperGameState {
        val blank = MinesweeperGameState.empty(config)
        val safeIndex = (config.size.rows / 2) * config.size.cols + config.size.cols / 2
        val laid = FieldGenerator.lay(blank, safeIndex, Random(seed))
        return MinesweeperRules.reveal(laid, safeIndex)
    }
}
