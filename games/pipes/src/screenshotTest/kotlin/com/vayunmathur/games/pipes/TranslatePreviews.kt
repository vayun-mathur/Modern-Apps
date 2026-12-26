package com.vayunmathur.games.pipes

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.pipes.data.CellPos
import com.vayunmathur.games.pipes.data.EndpointPair
import com.vayunmathur.games.pipes.data.LevelData
import com.vayunmathur.games.pipes.platform.DailyProgress
import com.vayunmathur.games.pipes.platform.GameBoardUiState
import com.vayunmathur.games.pipes.platform.PackProgress
import com.vayunmathur.games.pipes.platform.PipesActions
import com.vayunmathur.games.pipes.platform.PipesGameState
import com.vayunmathur.games.pipes.platform.SettingsActions
import com.vayunmathur.games.pipes.platform.SettingsUiState
import com.vayunmathur.games.pipes.ui.DailyLevelScreen
import com.vayunmathur.games.pipes.ui.GameBoardScreen
import com.vayunmathur.games.pipes.ui.LevelScreen
import com.vayunmathur.games.pipes.ui.PackListScreen
import com.vayunmathur.games.pipes.ui.PipesTheme
import com.vayunmathur.games.pipes.ui.SettingsScreen
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.util.LevelStats

/** Phone-shaped preview device matching [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Fixed deterministic epoch day (2025-11-08) for [DailyProgress] previews. */
private const val FIXED_DAILY_EPOCH_DAY = 20_400L

/**
 * Translation-only screenshot previews (`group = "translate"`) covering non-store screens,
 * dialogs, and states so `metadata_data/photos/games-pipes/strings.json` captures every
 * UI string for `git.maproj.org/translate`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-level-select", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90LevelSelect() {
        val levels =
            listOf(
                sampleRectLevel("5x5_001", optimalMoves = 4),
                sampleRectLevel("5x5_002", optimalMoves = 4),
                sampleRectLevel("5x5_003", optimalMoves = 4),
                sampleRectLevel("5x5_004", optimalMoves = 4),
            )
        val stats =
            mapOf(
                "5x5_001" to LevelStats(bestScore = 4),
                "5x5_002" to LevelStats(bestScore = 7),
            )
        PreviewStringCapture {
            PipesTheme {
                LevelScreen(
                    levels = levels,
                    levelStats = stats,
                    onBack = {},
                    onOpenLevel = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-settings", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91Settings() {
        PreviewStringCapture {
            PipesTheme {
                SettingsScreen(
                    state =
                        SettingsUiState(
                            colorblind = true,
                            reminderEnabled = true,
                            reminderHour = 20,
                            reminderMinute = 0,
                        ),
                    actions = SettingsActions.Noop,
                    onBack = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-restart-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92RestartDialog() {
        val level = sampleRectLevel("5x5_restart", optimalMoves = 2)
        PreviewStringCapture {
            PipesTheme {
                GameBoardScreen(
                    state =
                        GameBoardUiState(
                            levelData = level,
                            levelIndex = 0,
                            maxLevelIndex = 29,
                            gameState =
                                stateWithPaths(
                                    0 to
                                        listOf(
                                            CellPos(0, 0),
                                            CellPos(0, 1),
                                            CellPos(0, 2),
                                            CellPos(0, 3),
                                            CellPos(0, 4),
                                        ),
                                ),
                            moves = 1,
                            canUndo = true,
                        ),
                    actions = PipesActions.Noop,
                    onBack = {},
                    onLevelChange = {},
                    initialShowRestartConfirm = true,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-last-level-solved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93LastLevelSolved() {
        val level = sampleRectLevel("5x5_030", optimalMoves = 2)
        PreviewStringCapture {
            PipesTheme {
                GameBoardScreen(
                    state =
                        GameBoardUiState(
                            levelData = level,
                            levelIndex = 29,
                            maxLevelIndex = 29,
                            gameState =
                                stateWithPaths(
                                    0 to
                                        listOf(
                                            CellPos(0, 0),
                                            CellPos(0, 1),
                                            CellPos(0, 2),
                                            CellPos(0, 3),
                                            CellPos(0, 4),
                                        ),
                                    1 to
                                        listOf(
                                            CellPos(4, 0),
                                            CellPos(4, 1),
                                            CellPos(4, 2),
                                            CellPos(4, 3),
                                            CellPos(4, 4),
                                        ),
                                ),
                            isLevelWon = true,
                            isCompleted = true,
                            moves = 2,
                            bestScore = 2,
                            canUndo = true,
                        ),
                    actions = PipesActions.Noop,
                    onBack = {},
                    onLevelChange = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-fill-hint", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94FillHint() {
        // Every pair connected with empty cells left (including an empty bridge cell at (2, 2))
        // so both `fill_every_cell_hint` and `board_cell_with_feature` are captured.
        val level = sampleRectLevel("5x5_fill_hint", optimalMoves = 2, bridges = setOf(CellPos(2, 2)))
        PreviewStringCapture {
            PipesTheme {
                GameBoardScreen(
                    state =
                        GameBoardUiState(
                            levelData = level,
                            levelIndex = 3,
                            maxLevelIndex = 29,
                            gameState =
                                stateWithPaths(
                                    0 to
                                        listOf(
                                            CellPos(0, 0),
                                            CellPos(0, 1),
                                            CellPos(0, 2),
                                            CellPos(0, 3),
                                            CellPos(0, 4),
                                        ),
                                    1 to
                                        listOf(
                                            CellPos(4, 0),
                                            CellPos(4, 1),
                                            CellPos(4, 2),
                                            CellPos(4, 3),
                                            CellPos(4, 4),
                                        ),
                                ),
                            moves = 2,
                            canUndo = true,
                            showFillHint = true,
                        ),
                    actions = PipesActions.Noop,
                    onBack = {},
                    onLevelChange = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-daily-levels", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95DailyLevels() {
        val levels =
            listOf(
                sampleRectLevel("daily_20400_0", optimalMoves = 4),
                sampleRectLevel("daily_20400_1", optimalMoves = 4),
                sampleRectLevel("daily_20400_2", optimalMoves = 4),
                sampleRectLevel("daily_20400_3", optimalMoves = 4),
                sampleRectLevel("daily_20400_4", optimalMoves = 4),
            )
        val stats =
            mapOf(
                "daily_20400_0" to LevelStats(bestScore = 4),
                "daily_20400_1" to LevelStats(bestScore = 6),
            )
        PreviewStringCapture {
            PipesTheme {
                DailyLevelScreen(
                    levels = levels,
                    dailyStats = stats,
                    onBack = {},
                    onOpenLevel = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-packs-daily", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96PacksWithDaily() {
        PreviewStringCapture {
            PipesTheme {
                PackListScreen(
                    packs =
                        listOf(
                            PackProgress("5×5", "rectangular", 30, 30),
                            PackProgress("6×6", "rectangular", 22, 30),
                            PackProgress("7×7", "rectangular", 14, 30),
                        ),
                    onOpenPack = {},
                    onOpenSettings = {},
                    onOpenGameCenter = {},
                    daily =
                        DailyProgress(
                            day = FIXED_DAILY_EPOCH_DAY,
                            completed = 2,
                            total = 5,
                            streak = 4,
                        ),
                    onOpenDaily = {},
                )
            }
        }
    }

    private fun sampleRectLevel(
        id: String,
        optimalMoves: Int,
        bridges: Set<CellPos> = emptySet(),
    ): LevelData {
        val rows = 5
        val cols = 5
        val cells =
            buildSet {
                for (r in 0 until rows) for (c in 0 until cols) add(CellPos(r, c))
            }
        val dirs = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
        val adjacency =
            cells.associateWith { cell ->
                dirs.mapNotNull { (dr, dc) ->
                    CellPos(cell.row + dr, cell.col + dc).takeIf { it in cells }
                }
            }
        return LevelData(
            id = id,
            rows = rows,
            cols = cols,
            cells = cells,
            adjacency = adjacency,
            renderPositions = null,
            endpoints =
                listOf(
                    EndpointPair(0, listOf(CellPos(0, 0), CellPos(0, 4))),
                    EndpointPair(1, listOf(CellPos(4, 0), CellPos(4, 4))),
                ),
            bridges = bridges,
            optimalMoves = optimalMoves,
        )
    }

    private fun stateWithPaths(vararg entries: Pair<Int, List<CellPos>>): PipesGameState {
        val map = entries.toMap()
        val owners =
            buildMap {
                for ((color, path) in map) {
                    for (cell in path) putIfAbsent(cell, color)
                }
            }
        return PipesGameState(paths = map, cellOwner = owners)
    }
}
