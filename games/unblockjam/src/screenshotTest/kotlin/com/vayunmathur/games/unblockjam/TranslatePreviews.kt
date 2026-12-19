package com.vayunmathur.games.unblockjam

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.unblockjam.data.Block
import com.vayunmathur.games.unblockjam.data.Coord
import com.vayunmathur.games.unblockjam.data.Dimension
import com.vayunmathur.games.unblockjam.data.LevelData
import com.vayunmathur.games.unblockjam.data.LevelPack
import com.vayunmathur.games.unblockjam.data.PackColorScheme
import com.vayunmathur.games.unblockjam.platform.DailyProgress
import com.vayunmathur.games.unblockjam.platform.GameActions
import com.vayunmathur.games.unblockjam.platform.GameUiState
import com.vayunmathur.games.unblockjam.platform.SettingsActions
import com.vayunmathur.games.unblockjam.platform.SettingsUiState
import com.vayunmathur.games.unblockjam.ui.UnblockJamTheme
import com.vayunmathur.games.unblockjam.ui.dialogs.DailyReminderDialog
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.util.LevelStats

/** Phone-shaped preview device matching [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Fixed deterministic epoch day (2025-11-08) for [DailyProgress] previews. */
private const val FIXED_DAILY_EPOCH_DAY = 20_400L

private val PACK_COLORS =
    PackColorScheme(
        primary = 0xFF3D3021,
        secondary = 0xFF4A3B2A,
        tertiary = 0xFFFF0000,
        background = 0xFF4A3B2A,
        surface = 0xFF3D3021,
        primaryContainer = 0xFFFFA500,
        secondaryContainer = 0xFF6F5E55,
    )

private val BOARD =
    LevelData(
        id = "60",
        dimension = Dimension(6, 6),
        exit = Coord(6, 2),
        blocks =
            listOf(
                Block(Coord(0, 2), Dimension(2, 1), false),
                Block(Coord(2, 0), Dimension(1, 3), false),
                Block(Coord(4, 1), Dimension(1, 2), false),
                Block(Coord(2, 3), Dimension(3, 1), false),
                Block(Coord(3, 0), Dimension(2, 1), false),
                Block(Coord(5, 2), Dimension(1, 2), false),
                Block(Coord(3, 1), Dimension(1, 2), false),
                Block(Coord(2, 4), Dimension(3, 1), false),
                Block(Coord(0, 5), Dimension(3, 1), false),
                Block(Coord(5, 5), Dimension(1, 1), true),
            ),
        optimalMoves = 10,
    )

private val PACK =
    LevelPack(
        name = "Original Pack",
        levels = List(24) { index -> BOARD.copy(id = index.toString(), optimalMoves = 4 + index % 9) },
        colorScheme = PACK_COLORS,
    )

private val DAILY_PACK =
    LevelPack(
        name = "Daily Challenge",
        levels = List(5) { index -> BOARD.copy(id = "daily_20400_$index", optimalMoves = 6 + index) },
    )

private val DAILY_STATS =
    mapOf(
        "daily_20400_0" to LevelStats(6),
        "daily_20400_1" to LevelStats(9),
    )

private val PACK_NAMES =
    listOf(
        "Original Pack",
        "Walls I",
        "Walls II",
        "Walls III",
        "Large Pack",
    )

/**
 * Translation-only screenshot previews (`group = "translate"`) covering non-store screens,
 * dialogs, and states so `metadata_data/photos/games-unblockjam/strings.json` captures every
 * UI string for `git.maproj.org/translate`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-packs", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90Packs() {
        PreviewStringCapture {
            UnblockJamTheme {
                PackScreen(
                    packNames = PACK_NAMES,
                    onOpenPack = {},
                    onOpenGameCenter = {},
                    daily =
                        DailyProgress(
                            day = FIXED_DAILY_EPOCH_DAY,
                            completed = 2,
                            total = 5,
                            streak = 4L,
                        ),
                    onOpenDaily = {},
                    onOpenReminders = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-daily-challenge", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91DailyChallenge() {
        PreviewStringCapture {
            UnblockJamTheme {
                LevelScreen(
                    pack = DAILY_PACK,
                    levelStats = DAILY_STATS,
                    onOpenLevel = {},
                    title = stringResource(R.string.daily_challenge),
                    onNavigateBack = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-daily-reminder-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92DailyReminderDialog() {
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
    @Preview(name = "93-level-solved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93LevelSolved() {
        PreviewStringCapture {
            UnblockJamTheme(pack = PACK) {
                GameScreen(
                    state =
                        GameUiState(
                            levelData = BOARD,
                            levelIndex = 11,
                            maxLevelIndex = PACK.levels.lastIndex,
                            moves = 10,
                            bestScore = 10,
                            isCompleted = true,
                            isLevelWon = true,
                            canUndo = true,
                        ),
                    actions = GameActions.Noop,
                    onBack = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-last-level-solved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94LastLevelSolved() {
        PreviewStringCapture {
            UnblockJamTheme(pack = PACK) {
                GameScreen(
                    state =
                        GameUiState(
                            levelData = BOARD,
                            levelIndex = PACK.levels.lastIndex,
                            maxLevelIndex = PACK.levels.lastIndex,
                            moves = 0,
                            bestScore = 10,
                            isCompleted = true,
                            isLevelWon = true,
                            canUndo = false,
                        ),
                    actions = GameActions.Noop,
                    onBack = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-restart-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95RestartDialog() {
        DynamicTheme(darkTheme = true) {
            UnblockJamTheme(pack = PACK) {
                GameScreen(
                    state =
                        GameUiState(
                            levelData = BOARD,
                            levelIndex = 11,
                            maxLevelIndex = PACK.levels.lastIndex,
                            moves = 7,
                            bestScore = 12,
                            isCompleted = true,
                            canUndo = true,
                        ),
                    actions = GameActions.Noop,
                    onBack = {},
                )
            }
            ConfirmDialog(
                title = stringResource(R.string.restart_confirm_title),
                message = stringResource(R.string.restart_confirm_message),
                confirmLabel = stringResource(R.string.restart),
                dismissLabel = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }
}
