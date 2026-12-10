package com.vayunmathur.games.sudoku.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.sudoku.R
import com.vayunmathur.games.sudoku.data.ANSWER_MODE_LIVES
import com.vayunmathur.games.sudoku.data.SudokuGameState
import com.vayunmathur.games.sudoku.platform.SudokuActions
import com.vayunmathur.games.sudoku.platform.SudokuUiState
import com.vayunmathur.games.sudoku.ui.components.NumberPad
import com.vayunmathur.games.sudoku.ui.components.SudokuGrid
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconEraser
import com.vayunmathur.library.ui.IconLightbulb
import com.vayunmathur.library.ui.IconUndo
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.game.GameResultOverlay
import com.vayunmathur.library.ui.game.HeartsRow
import com.vayunmathur.library.ui.game.formatDuration
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth

/** Caps the grid on tablets, where a full-width board would put the digits absurdly far apart. */
private val BoardMaxWidth = 520.dp

/** Padding around the side-by-side (landscape) layout; the board is sized inside it. */
private val SideBySideHorizontal = Spacing.md
private val SideBySideVertical = Spacing.sm

/**
 * The board, with no dependency on the ViewModel so it can be rendered from a `@Preview` — see
 * `src/screenshotTest`.
 *
 * @param elapsedSeconds the clock, read lazily so a 1 Hz tick recomposes only the text that
 * shows it rather than the grid and pad.
 * @param onDialogShownChange told whenever a dialog over the board opens or closes, so the
 * stateful caller can pause the clock while the board is covered.
 */
@Composable
fun GameBoardScreen(
    state: SudokuUiState,
    actions: SudokuActions,
    onExit: () -> Unit,
    highlightMistakes: Boolean = true,
    elapsedSeconds: () -> Int = { 0 },
    onDialogShownChange: (Boolean) -> Unit = {},
) {
    val game = state.game
    val ended = game?.let { it.isWon || it.isGameOver } == true
    var confirmGiveUp by rememberSaveable { mutableStateOf(false) }
    val dialogShownChange by rememberUpdatedState(onDialogShownChange)
    LaunchedEffect(ended) { if (ended) confirmGiveUp = false }
    LaunchedEffect(confirmGiveUp) { dialogShownChange(confirmGiveUp) }
    DisposableEffect(Unit) { onDispose { dialogShownChange(false) } }

    AppScaffold(
        title = if (game == null) stringResource(R.string.app_name)
        else "${game.size.displayName()} · ${game.difficulty.displayName()}",
        onNavigateBack = onExit,
        alignment = AppBarAlignment.Center,
        isRefreshing = game == null || state.generating,
        refreshEnabled = false,
        actions = {
            if (game != null) ClockText(elapsedSeconds)
        },
    ) { padding ->
        // Short windows (landscape phones) and wide expanded windows in landscape
        // cannot fit board + pad + actions stacked, so the board sits beside the
        // controls instead of above them. Everything else keeps the stacked column.
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (game == null) {
                return@BoxWithConstraints
            }

            val sideBySide = isCompactHeight() || (isExpandedWidth() && maxWidth > maxHeight)
            // Hoisted out of the Row below: RowScope would shadow the
            // BoxWithConstraintsScope receiver and the size would not resolve.
            // Measured inside the Row's own padding: sizing from the raw maxHeight made
            // the square 2 * SideBySideVertical too tall for the space it actually gets,
            // so the Row squashed its height and the bottom row of cells was clipped.
            val boardSize = minOf(
                (maxWidth - SideBySideHorizontal * 2) * 0.62f,
                maxHeight - SideBySideVertical * 2,
            ).coerceAtLeast(0.dp)
            if (sideBySide) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = SideBySideHorizontal, vertical = SideBySideVertical),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Inputs first (left in LTR): number pad and actions sit beside
                    // the board rather than under it, so neither is pushed off the
                    // short landscape height.
                    Column(
                        Modifier
                            .weight(1f)
                            // No fillMaxHeight: the column wraps its content and the
                            // parent Row's CenterVertically centers the whole block
                            // beside the board. Still scrolls if it overflows.
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        StatusRow(game)

                        NumberPad(
                            game = game,
                            onDigit = actions::enterDigit,
                            modifier = Modifier.fillMaxWidth(),
                            rejected = state.rejectedDigit,
                        )

                        ActionBar(state, actions, onExit) { confirmGiveUp = true }
                    }
                    // Height-sized square: the board is what the height allows.
                    // Capped at a share of the width so a narrow-but-short window
                    // still leaves room for the inputs.
                    SudokuGrid(
                        game = game,
                        onSelect = actions::selectCell,
                        modifier = Modifier.size(boardSize),
                        highlightMistakes = highlightMistakes,
                    )
                }
            } else {
                Column(
                    Modifier
                        .widthIn(max = BoardMaxWidth)
                        .fillMaxWidth()
                        // Safety net for short-but-not-compact windows (an 800dp-tall
                        // desktop window still overflows the stacked 9x9 slightly).
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    SudokuGrid(
                        game = game,
                        onSelect = actions::selectCell,
                        modifier = Modifier.fillMaxWidth(),
                        highlightMistakes = highlightMistakes,
                    )

                    StatusRow(game)

                    NumberPad(
                        game = game,
                        onDigit = actions::enterDigit,
                        modifier = Modifier.fillMaxWidth(),
                        rejected = state.rejectedDigit,
                    )

                    ActionBar(state, actions, onExit) { confirmGiveUp = true }
                }
            }

            if (game.isWon) {
                GameResultOverlay(
                    title = stringResource(R.string.congratulations),
                    won = true,
                    // A fresh puzzle: replaying the solved grid could never count as a win.
                    onPlayAgain = { actions.playAgain() },
                    onBack = onExit,
                ) {
                    Text("${stringResource(UiR.string.game_time)}: ${formatDuration(elapsedSeconds())}")
                    if (game.hintsUsed > 0) {
                        Text(
                            "${stringResource(R.string.hints_used)}: ${game.hintsUsed}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Answer mode spent its last life: the board is dead, and the only way forward is a
            // fresh attempt at the same puzzle — restart keeps the grid and refills the lives.
            if (game.isGameOver) {
                GameResultOverlay(
                    title = stringResource(R.string.out_of_lives),
                    won = false,
                    onPlayAgain = { actions.restart() },
                    playAgainLabel = stringResource(R.string.try_again),
                    onBack = onExit,
                ) {
                    Text(stringResource(R.string.out_of_lives_message))
                }
            }
        }
    }

    if (confirmGiveUp && game != null && !ended) {
        ConfirmDialog(
            title = stringResource(R.string.confirm_give_up_title),
            message = stringResource(R.string.confirm_give_up_message),
            confirmLabel = stringResource(R.string.give_up),
            dismissLabel = stringResource(UiR.string.cancel),
            destructive = true,
            onConfirm = {
                actions.giveUp()
                onExit()
            },
            onDismiss = { confirmGiveUp = false },
        )
    }
}

/** Its own restart scope, so the per-second tick recomposes this text and nothing else. */
@Composable
private fun ClockText(elapsedSeconds: () -> Int) {
    Text(
        formatDuration(elapsedSeconds()),
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.padding(end = Spacing.lg),
    )
}

@Composable
private fun HintsUsed(hintsUsed: Int) {
    if (hintsUsed > 0) {
        Text(
            "${stringResource(R.string.hints_used)}: $hintsUsed",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The status line above the pad: hints so far, and the lives left in answer mode.
 *
 * Nothing renders for a classic game with no hints yet, exactly as before — the row only exists
 * when it has something to say.
 */
@Composable
private fun StatusRow(game: SudokuGameState) {
    if (game.hintsUsed == 0 && !game.answerMode) return
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            HintsUsed(game.hintsUsed)
        }
        if (game.answerMode) {
            HeartsRow(remaining = game.livesRemaining, total = ANSWER_MODE_LIVES)
        }
    }
}

/** Tighter than a text button's default padding: the content is an icon over a short label. */
private val ActionPadding = PaddingValues(horizontal = Spacing.xs, vertical = Spacing.sm)

/** One board action's content: its icon above its label, centred. */
@Composable
private fun ActionLabel(icon: @Composable () -> Unit, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        icon()
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ActionBar(
    state: SudokuUiState,
    actions: SudokuActions,
    onExit: () -> Unit,
    onRequestGiveUpConfirm: () -> Unit,
) {
    val game = state.game ?: return
    // Won or out of lives: the board takes no more input, so erase, undo and hint go quiet too.
    // Undo in particular would otherwise restore pre-win entries under a board still marked won.
    val ended = game.isWon || game.isGameOver
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            // Icon over label, as in other Sudoku apps: the four actions stay legible
            // side by side on a phone, where icon-plus-label in a row would crowd.
            // Tonal fill is the "on" state for notes mode; the label alone is too easy to miss.
            if (game.notesMode) {
                FilledTonalButton(
                    onClick = { actions.toggleNotesMode() },
                    modifier = Modifier.weight(1f),
                    enabled = !ended,
                    contentPadding = ActionPadding,
                ) { ActionLabel({ IconEdit(Modifier.size(20.dp)) }, stringResource(R.string.notes)) }
            } else {
                OutlinedButton(
                    onClick = { actions.toggleNotesMode() },
                    modifier = Modifier.weight(1f),
                    enabled = !ended,
                    contentPadding = ActionPadding,
                ) { ActionLabel({ IconEdit(Modifier.size(20.dp)) }, stringResource(R.string.notes)) }
            }
            OutlinedButton(
                onClick = { actions.clearCell() },
                modifier = Modifier.weight(1f),
                enabled = !ended,
                contentPadding = ActionPadding,
            ) { ActionLabel({ IconEraser(Modifier.size(20.dp)) }, stringResource(R.string.erase)) }
            OutlinedButton(
                onClick = { actions.undo() },
                modifier = Modifier.weight(1f),
                enabled = state.canUndo && !ended,
                contentPadding = ActionPadding,
            ) {
                ActionLabel(
                    { IconUndo(Modifier.size(20.dp)) },
                    stringResource(UiR.string.undo),
                )
            }
            OutlinedButton(
                onClick = { actions.hint() },
                modifier = Modifier.weight(1f),
                enabled = !ended,
                contentPadding = ActionPadding,
            ) { ActionLabel({ IconLightbulb(Modifier.size(20.dp)) }, stringResource(R.string.hint)) }
        }
        TextButton(
            onClick = {
                // A finished puzzle has nothing to lose; only confirm mid-game,
                // when giving up records a loss.
                if (!ended) {
                    onRequestGiveUpConfirm()
                } else {
                    actions.giveUp()
                    onExit()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.give_up)) }
    }
}
