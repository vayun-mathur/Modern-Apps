package com.vayunmathur.games.sudoku.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.vayunmathur.library.ui.LocalTextStyle
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.game.GameResultOverlay
import com.vayunmathur.library.ui.game.HeartsRow
import com.vayunmathur.library.ui.game.formatDuration
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth

/** Caps the stacked grid on medium screens so digits never drift too far apart. */
private val BoardMaxWidth = 520.dp

/** Caps the side-by-side layout on large tablets/desktops so board and controls stay cohesive. */
private val SideBySideMaxWidth = 1040.dp

/** Maximum square size of the board in side-by-side mode on large displays. */
private val SideBySideBoardMaxSize = 600.dp

/** Minimum accessible touch target height for board action controls. */
private val MinTouchTargetHeight = 48.dp

/** Padding around the side-by-side layout; the board is sized inside it. */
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
    initialConfirmGiveUp: Boolean = false,
) {
    val game = state.game
    val ended = game?.let { it.isWon || it.isGameOver } == true
    var confirmGiveUp by rememberSaveable { mutableStateOf(initialConfirmGiveUp) }
    val dialogShownChange by rememberUpdatedState(onDialogShownChange)
    LaunchedEffect(ended) { if (ended) confirmGiveUp = false }
    LaunchedEffect(confirmGiveUp) { dialogShownChange(confirmGiveUp) }
    DisposableEffect(Unit) { onDispose { dialogShownChange(false) } }

    AppScaffold(
        title =
            if (game == null) {
                stringResource(R.string.app_name)
            } else {
                "${game.size.displayName()} · ${game.difficulty.displayName()}"
            },
        onNavigateBack = onExit,
        alignment = AppBarAlignment.Center,
        isRefreshing = game == null || state.generating,
        refreshEnabled = false,
        actions = {
            if (game != null) ClockText(elapsedSeconds)
        },
    ) { padding ->
        // Short windows (landscape phones) and expanded windows (tablets, foldables, desktops)
        // place the controls beside the board instead of stacking them vertically.
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (game == null) {
                return@BoxWithConstraints
            }

            val sideBySide = isCompactHeight() || isExpandedWidth()
            val effectiveWidth = minOf(maxWidth, SideBySideMaxWidth)
            // Hoisted out of the Row below: RowScope would shadow BoxWithConstraintsScope.
            // Measured inside the Row's own padding so the square never clips on landscape phones.
            val boardSize =
                minOf(
                    (effectiveWidth - SideBySideHorizontal * 2) * 0.60f,
                    maxHeight - SideBySideVertical * 2,
                ).coerceIn(0.dp, SideBySideBoardMaxSize)

            if (sideBySide) {
                SideBySideBoard(
                    state = state,
                    game = game,
                    actions = actions,
                    highlightMistakes = highlightMistakes,
                    boardSize = boardSize,
                    onExit = onExit,
                    onRequestGiveUpConfirm = { confirmGiveUp = true },
                )
            } else {
                StackedBoard(
                    state = state,
                    game = game,
                    actions = actions,
                    highlightMistakes = highlightMistakes,
                    onExit = onExit,
                    onRequestGiveUpConfirm = { confirmGiveUp = true },
                )
            }

            GameResultOverlays(
                game = game,
                actions = actions,
                elapsedSeconds = elapsedSeconds,
                onExit = onExit,
            )
        }
    }

    if (confirmGiveUp && game != null && !ended) {
        ConfirmDialog(
            title = stringResource(R.string.confirm_give_up_title),
            message = stringResource(R.string.confirm_give_up_message),
            confirmLabel = stringResource(R.string.give_up),
            dismissLabel = stringResource(R.string.cancel),
            destructive = true,
            onConfirm = {
                actions.giveUp()
                onExit()
            },
            onDismiss = { confirmGiveUp = false },
        )
    }
}

@Composable
private fun SideBySideBoard(
    state: SudokuUiState,
    game: SudokuGameState,
    actions: SudokuActions,
    highlightMistakes: Boolean,
    boardSize: Dp,
    onExit: () -> Unit,
    onRequestGiveUpConfirm: () -> Unit,
) {
    Row(
        Modifier
            .widthIn(max = SideBySideMaxWidth)
            .fillMaxSize()
            .padding(horizontal = SideBySideHorizontal, vertical = SideBySideVertical),
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Inputs first (left in LTR): number pad and actions sit beside the board rather
        // than under it, so neither is pushed off short landscape or wide tablet screens.
        Column(
            Modifier
                .weight(1f)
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

            ActionBar(state, actions, onExit, onRequestGiveUpConfirm)
        }
        SudokuGrid(
            game = game,
            onSelect = actions::selectCell,
            modifier = Modifier.size(boardSize),
            highlightMistakes = highlightMistakes,
        )
    }
}

@Composable
private fun StackedBoard(
    state: SudokuUiState,
    game: SudokuGameState,
    actions: SudokuActions,
    highlightMistakes: Boolean,
    onExit: () -> Unit,
    onRequestGiveUpConfirm: () -> Unit,
) {
    Column(
        Modifier
            .widthIn(max = BoardMaxWidth)
            .fillMaxWidth()
            // Safety net for medium windows where a stacked 9x9 slightly exceeds viewport height.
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

        ActionBar(state, actions, onExit, onRequestGiveUpConfirm)
    }
}

@Composable
private fun GameResultOverlays(
    game: SudokuGameState,
    actions: SudokuActions,
    elapsedSeconds: () -> Int,
    onExit: () -> Unit,
) {
    if (game.isWon) {
        GameResultOverlay(
            title = stringResource(R.string.congratulations),
            won = true,
            // A fresh puzzle: replaying the solved grid could never count as a win.
            onPlayAgain = { actions.playAgain() },
            onBack = onExit,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                LabeledValue(
                    label = stringResource(R.string.game_time),
                    value = formatDuration(elapsedSeconds()),
                )
                if (game.hintsUsed > 0) {
                    LabeledValue(
                        label = stringResource(R.string.hints_used),
                        value = game.hintsUsed.toString(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
            Text(
                stringResource(R.string.out_of_lives_message),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** Its own restart scope, so the per-second tick recomposes this text and nothing else. */
@Composable
private fun ClockText(elapsedSeconds: () -> Int) {
    val formatted = formatDuration(elapsedSeconds())
    val timeLabel = stringResource(R.string.game_time)
    Text(
        formatted,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        softWrap = false,
        modifier =
            Modifier
                .padding(end = Spacing.lg)
                .semantics { contentDescription = "$timeLabel: $formatted" },
    )
}

@Composable
private fun HintsUsed(hintsUsed: Int) {
    if (hintsUsed > 0) {
        LabeledValue(
            label = stringResource(R.string.hints_used),
            value = hintsUsed.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * Renders `<label>: <value>` with separate unmerged text nodes for the localized label and its
 * runtime value while exposing the combined phrase to accessibility and merged-tree queries.
 */
@Composable
private fun LabeledValue(
    label: String,
    value: String,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier.clearAndSetSemantics {
                text = AnnotatedString("$label: $value")
            },
    ) {
        Text(label, style = style, color = color, maxLines = 1, softWrap = false)
        Text(
            ": $value",
            style = style,
            color = color,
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
            HeartsRow(
                remaining = game.livesRemaining,
                total = ANSWER_MODE_LIVES,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** Tighter than a text button's default padding: the content is an icon over a short label. */
private val ActionPadding = PaddingValues(horizontal = Spacing.xs, vertical = Spacing.sm)

/** One board action's content: decorative icon above its spoken label, centred. */
@Composable
private fun ActionLabel(
    icon: @Composable () -> Unit,
    label: String,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        // Clear icon semantics so TalkBack announces only the button's label rather than
        // redundant or unrelated icon descriptions (e.g. "Warmth, Hint" or "Undo, Undo").
        Box(Modifier.clearAndSetSemantics {}) { icon() }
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
    val notesToggleState = if (game.notesMode) ToggleableState.On else ToggleableState.Off
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            val notesModifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = MinTouchTargetHeight)
                    .semantics { toggleableState = notesToggleState }
            if (game.notesMode) {
                FilledTonalButton(
                    onClick = { actions.toggleNotesMode() },
                    modifier = notesModifier,
                    enabled = !ended,
                    contentPadding = ActionPadding,
                ) { ActionLabel({ IconEdit(Modifier.size(20.dp)) }, stringResource(R.string.notes)) }
            } else {
                OutlinedButton(
                    onClick = { actions.toggleNotesMode() },
                    modifier = notesModifier,
                    enabled = !ended,
                    contentPadding = ActionPadding,
                ) { ActionLabel({ IconEdit(Modifier.size(20.dp)) }, stringResource(R.string.notes)) }
            }
            OutlinedButton(
                onClick = { actions.clearCell() },
                modifier = Modifier.weight(1f).heightIn(min = MinTouchTargetHeight),
                enabled = !ended,
                contentPadding = ActionPadding,
            ) { ActionLabel({ IconEraser(Modifier.size(20.dp)) }, stringResource(R.string.erase)) }
            OutlinedButton(
                onClick = { actions.undo() },
                modifier = Modifier.weight(1f).heightIn(min = MinTouchTargetHeight),
                enabled = state.canUndo && !ended,
                contentPadding = ActionPadding,
            ) {
                ActionLabel(
                    { IconUndo(Modifier.size(20.dp)) },
                    stringResource(R.string.undo),
                )
            }
            OutlinedButton(
                onClick = { actions.hint() },
                modifier = Modifier.weight(1f).heightIn(min = MinTouchTargetHeight),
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
            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTargetHeight),
        ) { Text(stringResource(R.string.give_up)) }
    }
}
