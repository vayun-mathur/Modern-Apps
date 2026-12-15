package com.vayunmathur.games.sudoku

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.sudoku.data.BoardSize
import com.vayunmathur.games.sudoku.data.Difficulty
import com.vayunmathur.games.sudoku.data.GameStats
import com.vayunmathur.games.sudoku.data.SudokuGameState
import com.vayunmathur.games.sudoku.domain.SudokuGenerator
import com.vayunmathur.games.sudoku.platform.SudokuActions
import com.vayunmathur.games.sudoku.platform.SudokuUiState
import com.vayunmathur.games.sudoku.ui.GameBoardScreen
import com.vayunmathur.games.sudoku.ui.HomeScreen
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import kotlin.random.Random

/** Phone-shaped viewport matching the store-listing previews. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translator-only previews (`group = "translate"`) covering non-store screens, dialogs,
 * overlays, and board states so every translatable string has an exact bounding box in
 * `metadata_data/photos/games-sudoku/strings.json`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-home", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90Home() {
        val active =
            game(
                size = BoardSize.NINE,
                difficulty = Difficulty.MEDIUM,
                seed = 9001,
                filled = 10,
                selected = 40,
            )
        val stats =
            mapOf(
                BoardSize.SIX to GameStats(gamesPlayed = 14, gamesWon = 12, bestTimeSeconds = 98),
                BoardSize.NINE to GameStats(gamesPlayed = 9, gamesWon = 7, bestTimeSeconds = 312),
                BoardSize.TWELVE to GameStats(gamesPlayed = 3, gamesWon = 2, bestTimeSeconds = 745),
            )
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                active = active,
                answerMode = true,
                highlightMistakes = true,
                sizeStats = stats,
                onAnswerModeChange = {},
                onHighlightMistakesChange = {},
                onContinue = {},
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-answer-mode", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91AnswerMode() {
        val base =
            game(
                size = BoardSize.NINE,
                difficulty = Difficulty.HARD,
                seed = 9101,
                filled = 12,
                selected = 32,
                answerMode = true,
            )
        Board(
            game = base.copy(livesRemaining = 2, hintsUsed = 2),
            elapsed = 194,
        )
    }

    @PreviewTest
    @Preview(name = "92-mistakes", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92Mistakes() {
        val base =
            game(
                size = BoardSize.NINE,
                difficulty = Difficulty.MEDIUM,
                seed = 9201,
                filled = 10,
                selected = 40,
            )
        val entries = base.entries.toMutableList()
        val notes = base.notes.toMutableList()
        val side = base.size.side
        val blanks = base.givens.indices.filter { base.valueAt(it) == 0 }

        var wrongCell = -1
        var wrongDigit = 0
        for (idx in blanks) {
            val peerValues =
                (0 until base.size.cellCount)
                    .filter { other ->
                        other != idx &&
                            (
                                other / side == idx / side ||
                                    other % side == idx % side ||
                                    base.size.boxOf(other) == base.size.boxOf(idx)
                            )
                    }.map { base.valueAt(it) }
                    .toSet()
            val candidate = (1..side).firstOrNull { it != base.solution[idx] && it !in peerValues }
            if (candidate != null) {
                entries[idx] = candidate
                wrongCell = idx
                wrongDigit = candidate
                break
            }
        }

        val conflictCell =
            blanks.first { idx ->
                if (idx == wrongCell) return@first false
                val rowStart = (idx / side) * side
                (rowStart until rowStart + side).any { base.isGiven(it) && base.givens[it] != wrongDigit }
            }
        val rowStart = (conflictCell / side) * side
        val rowGiven = (rowStart until rowStart + side).first { base.isGiven(it) && base.givens[it] != wrongDigit }
        entries[conflictCell] = base.givens[rowGiven]

        blanks
            .filter { it != wrongCell && it != conflictCell }
            .take(4)
            .forEach { idx ->
                val d1 = base.solution[idx]
                val d2 = (d1 % side) + 1
                notes[idx] = (1 shl (d1 - 1)) or (1 shl (d2 - 1))
            }

        Board(
            game =
                base.copy(
                    entries = entries,
                    notes = notes,
                    selected = wrongCell.takeIf { it >= 0 } ?: conflictCell,
                    hintsUsed = 1,
                ),
            elapsed = 185,
        )
    }

    @PreviewTest
    @Preview(name = "93-game-over", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93GameOver() {
        val base =
            game(
                size = BoardSize.NINE,
                difficulty = Difficulty.EXPERT,
                seed = 9301,
                filled = 8,
                answerMode = true,
            )
        Board(
            game = base.copy(livesRemaining = 0, hintsUsed = 1),
            elapsed = 278,
        )
    }

    @PreviewTest
    @Preview(name = "94-give-up", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94GiveUp() {
        val base =
            game(
                size = BoardSize.NINE,
                difficulty = Difficulty.MEDIUM,
                seed = 9401,
                filled = 9,
                selected = 22,
            )
        Board(
            game = base,
            elapsed = 142,
            initialConfirmGiveUp = true,
        )
    }

    @PreviewTest
    @Preview(name = "95-game-center", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95GameCenter() {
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
    private fun Board(
        game: SudokuGameState,
        elapsed: Int,
        initialConfirmGiveUp: Boolean = false,
    ) {
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state = SudokuUiState(game = game, canUndo = game.moveCount > 0),
                actions = SudokuActions.Noop,
                onExit = {},
                elapsedSeconds = { elapsed },
                initialConfirmGiveUp = initialConfirmGiveUp,
            )
        }
    }

    private fun game(
        size: BoardSize,
        difficulty: Difficulty,
        seed: Int,
        filled: Int,
        selected: Int = -1,
        answerMode: Boolean = false,
    ): SudokuGameState {
        val puzzle = SudokuGenerator.generate(size, difficulty, Random(seed))
        val state = SudokuGameState.from(puzzle, answerMode = answerMode)
        val blanks =
            puzzle.givens.indices
                .filter { puzzle.givens[it] == 0 }
                .take(filled)
        val entries = state.entries.toMutableList()
        blanks.forEach { entries[it] = puzzle.solution[it] }
        return state.copy(
            entries = entries,
            selected = selected,
            moveCount = filled,
        )
    }
}
