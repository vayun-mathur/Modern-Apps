package com.vayunmathur.games.nonogram.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.nonogram.R
import com.vayunmathur.games.nonogram.data.GameMode
import com.vayunmathur.games.nonogram.data.MarkMode
import com.vayunmathur.games.nonogram.data.NonogramGameState
import com.vayunmathur.games.nonogram.data.STARTING_HEARTS
import com.vayunmathur.games.nonogram.platform.NonogramGameActions
import com.vayunmathur.games.nonogram.platform.NonogramUiState
import com.vayunmathur.games.nonogram.ui.components.NonogramBoard
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconNotifications
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.DailyStreakText
import com.vayunmathur.library.ui.game.GameModeChooser
import com.vayunmathur.library.ui.game.GameTopBarActions
import com.vayunmathur.library.ui.game.HeartsRow
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth

/** Caps the board on phones and compact-height windows so cells stay proportionate. */
private val BoardMaxWidth = 460.dp

/** Roomier board ceiling on tall Expanded tablets where a 15x15 grid benefits from larger cells. */
private val ExpandedBoardMaxWidth = 560.dp

/** Caps the side-by-side board + controls row on wide desktop/tablet displays so they stay paired. */
private val ExpandedLayoutMaxWidth = 960.dp

/** Bounds the hearts-and-controls panel beside the board on wide and landscape windows. */
private val NonogramSidePanelMinWidth = 200.dp
private val NonogramSidePanelWidth = 280.dp
private val ExpandedSidePanelWidth = 320.dp
private const val SIDE_PANEL_FRACTION = 0.36f
private val MinTouchTarget = 48.dp

/**
 * Chooses what a plain tap does.
 *
 * Two segments rather than a single switch, because filling and crossing are peers: neither is the off
 * state of the other.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MarkModeToggle(
    mode: MarkMode,
    onSelect: (MarkMode) -> Unit,
) {
    SingleChoiceSegmentedButtonRow {
        val options =
            listOf(
                MarkMode.FILL to R.string.mode_fill,
                MarkMode.CROSS to R.string.mode_cross,
            )
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                onClick = { onSelect(value) },
                selected = mode == value,
                modifier = Modifier.heightIn(min = MinTouchTarget),
            ) {
                Text(
                    stringResource(label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LiveHeartsRow(remaining: Int) {
    Box(
        Modifier.semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
        },
    ) {
        HeartsRow(remaining = remaining, total = STARTING_HEARTS)
    }
}

/**
 * The board, with no dependency on the ViewModel so it can be rendered from a `@Preview` — see
 * `src/screenshotTest`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NonogramGameScreen(
    state: NonogramUiState,
    actions: NonogramGameActions,
    onOpenReminders: () -> Unit,
    onOpenGameCenter: () -> Unit,
) {
    val daily = state.mode == GameMode.DAILY
    val isLoading = state.generating || (state.game == null && !state.generationFailed)
    AppScaffold(
        title = {
            GameModeChooser(
                selected = state.mode,
                options = GameMode.entries,
                // The ladder mode folds the level into its label, so the bar needs no second title.
                label = { mode ->
                    when (mode) {
                        GameMode.CASUAL -> stringResource(R.string.level_title, state.level)
                        GameMode.DAILY -> stringResource(R.string.mode_daily)
                    }
                },
                menuLabel = { mode ->
                    stringResource(
                        when (mode) {
                            GameMode.CASUAL -> R.string.mode_casual
                            GameMode.DAILY -> R.string.mode_daily
                        },
                    )
                },
                onSelect = actions::setGameMode,
            )
        },
        alignment = AppBarAlignment.Center,
        actions = {
            IconButton(onClick = onOpenReminders) {
                IconNotifications(contentDescription = stringResource(R.string.daily_reminder_title))
            }
            GameTopBarActions(
                onOpenGameCenter = onOpenGameCenter,
            )
        },
        isRefreshing = isLoading,
        refreshEnabled = false,
    ) { padding ->
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val expandedWidth = isExpandedWidth()
            val compactHeight = isCompactHeight()
            val tallExpanded = expandedWidth && !compactHeight
            // Wide windows and medium/compact-height landscape windows put controls beside the board.
            // Short portrait windows stay stacked so a narrow width is never halved.
            val sidePanel = expandedWidth || ((isMediumWidth() || compactHeight) && maxWidth > maxHeight)
            val maxSidePanelWidth = if (tallExpanded) ExpandedSidePanelWidth else NonogramSidePanelWidth
            val sidePanelWidth =
                (maxWidth * SIDE_PANEL_FRACTION)
                    .coerceIn(NonogramSidePanelMinWidth, maxSidePanelWidth)
            val boardMaxWidth = if (tallExpanded) ExpandedBoardMaxWidth else BoardMaxWidth
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                val game = state.game
                when {
                    state.generationFailed ->
                        ErrorState(
                            title = stringResource(R.string.generation_failed),
                            retryLabel = stringResource(R.string.try_again),
                            onRetry = { actions.retryGeneration() },
                            modifier = Modifier.weight(1f),
                        )

                    game == null -> Box(Modifier.weight(1f).fillMaxWidth())

                    sidePanel -> {
                        DesktopMaxWidthContainer(
                            modifier = Modifier.weight(1f),
                            maxWidth = ExpandedLayoutMaxWidth,
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.weight(1f).fillMaxHeight(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    NonogramBoard(
                                        game = game,
                                        actions = actions,
                                        markMode = state.markMode,
                                        modifier =
                                            Modifier
                                                .widthIn(max = boardMaxWidth)
                                                .fillMaxWidth(),
                                    )
                                }
                                Column(
                                    Modifier
                                        .width(sidePanelWidth)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState()),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement =
                                        Arrangement.spacedBy(
                                            Spacing.md,
                                            Alignment.CenterVertically,
                                        ),
                                ) {
                                    if (daily) {
                                        DailyStreakText(state.dailyStreak)
                                    }
                                    LiveHeartsRow(remaining = game.hearts)
                                    NonogramControls(
                                        game = game,
                                        state = state,
                                        actions = actions,
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        if (daily) {
                            DailyStreakText(state.dailyStreak)
                        }
                        LiveHeartsRow(remaining = game.hearts)

                        // The board takes whatever height the hearts and controls leave and
                        // sizes itself to fit it, so the controls are never pushed off-screen.
                        Box(
                            Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            NonogramBoard(
                                game = game,
                                actions = actions,
                                markMode = state.markMode,
                                modifier =
                                    Modifier
                                        .widthIn(max = BoardMaxWidth)
                                        .fillMaxWidth(),
                            )
                        }

                        Column(
                            Modifier
                                .widthIn(max = BoardMaxWidth)
                                .fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Spacing.md),
                        ) {
                            NonogramControls(
                                game = game,
                                state = state,
                                actions = actions,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Win/lose banner plus the mark-mode toggle, restart and next-level buttons.
 *
 * Shared by the stacked phone layout and the expanded side panel so the two
 * never drift apart; emits items directly into the caller's column.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NonogramControls(
    game: NonogramGameState,
    state: NonogramUiState,
    actions: NonogramGameActions,
) {
    val daily = state.mode == GameMode.DAILY
    var confirmRestart by rememberSaveable(game.puzzle, game.mode, game.level) { mutableStateOf(false) }
    // Restart clears every mark, so only ask when there is something to lose:
    // auto-crosses don't count because zero-clue lines re-derive them identically.
    val hasProgress =
        game.filled.isNotEmpty() ||
            game.crossed.isNotEmpty() ||
            game.revealedBlanks.isNotEmpty()
    when {
        game.isWon -> {
            Text(
                stringResource(R.string.solved),
                modifier =
                    Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                        heading()
                    },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
            if (daily) {
                Text(
                    stringResource(R.string.daily_come_back_tomorrow),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            } else {
                // Disabled while the next puzzle generates, so a double tap cannot advance twice.
                Button(
                    onClick = { actions.nextLevel() },
                    enabled = !state.generating,
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
                ) {
                    Text(
                        stringResource(R.string.next_level),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        game.isFailed -> {
            Text(
                stringResource(R.string.out_of_hearts),
                modifier =
                    Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                        heading()
                    },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = { actions.restartLevel() },
                modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
            ) {
                Text(
                    stringResource(R.string.try_again),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        else -> {
            MarkModeToggle(state.markMode, actions::setMarkMode)
            // Fresh means the player has placed nothing of their own; auto-crosses on
            // zero-clue lines must not hide the gesture hint on an untouched board.
            if (!hasProgress) {
                Text(
                    stringResource(
                        if (state.markMode == MarkMode.CROSS) {
                            R.string.how_to_play_cross
                        } else {
                            R.string.how_to_play_fill
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                OutlinedButton(
                    onClick = { actions.undo() },
                    enabled = state.canUndo,
                    modifier = Modifier.heightIn(min = MinTouchTarget),
                ) {
                    Text(
                        stringResource(R.string.undo),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = { if (hasProgress) confirmRestart = true else actions.restartLevel() },
                    modifier = Modifier.heightIn(min = MinTouchTarget),
                ) {
                    Text(
                        stringResource(R.string.restart),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (confirmRestart && !game.isOver && hasProgress) {
        ConfirmDialog(
            title = stringResource(R.string.confirm_restart_title),
            message = stringResource(R.string.confirm_restart_message),
            confirmLabel = stringResource(R.string.restart),
            dismissLabel = stringResource(R.string.cancel),
            destructive = true,
            onConfirm = { actions.restartLevel() },
            onDismiss = { confirmRestart = false },
        )
    }
}
