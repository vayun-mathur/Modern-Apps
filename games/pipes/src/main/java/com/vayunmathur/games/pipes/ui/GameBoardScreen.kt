package com.vayunmathur.games.pipes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.pipes.R
import com.vayunmathur.games.pipes.platform.GameBoardUiState
import com.vayunmathur.games.pipes.platform.PipesActions
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.LevelPickerBox
import com.vayunmathur.library.ui.game.MovesBox
import com.vayunmathur.library.ui.R as UiR

/**
 * The game screen. [onBackToPacks] is offered after solving a pack's last level, where
 * there is no next level to go to; it defaults to plain back navigation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameBoardScreen(
    state: GameBoardUiState,
    actions: PipesActions,
    onBack: () -> Unit,
    onLevelChange: (Int) -> Unit,
    onBackToPacks: () -> Unit = onBack,
) {
    var showRestartConfirm by remember(state.levelData.id) { mutableStateOf(false) }
    if (showRestartConfirm && state.canUndo && !state.isLevelWon) {
        RestartConfirmDialog(
            onConfirm = { actions.onRestart() },
            onDismiss = { showRestartConfirm = false },
        )
    }
    AppScaffold(title = "", onNavigateBack = onBack) { innerPadding ->
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val infoBoxes = @Composable {
                LevelPickerBox(
                    levelIndex = state.levelIndex,
                    onLevelChange = onLevelChange,
                    isCompleted = state.isCompleted,
                    maxLevelIndex = state.maxLevelIndex,
                )
                MovesBox(
                    moves = state.moves,
                    bestScore = state.bestScore,
                    optimalMoves = state.levelData.optimalMoves,
                )
            }
            val actionButtons = @Composable {
                if (!state.isLevelWon) {
                    Button(
                        onClick = { actions.onUndo() },
                        enabled = state.canUndo,
                    ) {
                        Text(
                            text = stringResource(UiR.string.undo),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Button(
                        onClick = { showRestartConfirm = true },
                        enabled = state.canUndo,
                    ) {
                        Text(
                            text = stringResource(UiR.string.restart),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (state.levelIndex < state.maxLevelIndex) {
                    Button(
                        onClick = { onLevelChange(state.levelIndex + 1) },
                    ) {
                        Text(
                            text = stringResource(UiR.string.next_level),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    // Last level of the pack: Undo/Restart are gone, so never leave this row empty.
                    Button(onClick = onBackToPacks) {
                        Text(
                            text = stringResource(R.string.back_to_packs),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            val status = @Composable { StatusLine(state) }
            val board = @Composable { boardModifier: Modifier ->
                GameBoard(
                    levelData = state.levelData,
                    gameState = state.gameState,
                    activeColor = state.activeColor,
                    activePath = state.activePath,
                    onStartDraw = actions::startDraw,
                    onExtendPath = actions::extendPath,
                    onCommitDraw = actions::commitDraw,
                    isLevelWon = state.isLevelWon,
                    colorblind = state.colorblind,
                    modifier = boardModifier,
                )
            }
            BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp)) {
                if (maxWidth > maxHeight) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            board(Modifier.fillMaxSize())
                        }
                        Column(
                            modifier =
                                Modifier
                                    .widthIn(max = LANDSCAPE_PANEL_MAX_WIDTH_DP.dp)
                                    .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            infoBoxes()
                            status()
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actionButtons() }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceAround,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            infoBoxes()
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            board(Modifier.fillMaxSize())
                        }
                        status()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            actionButtons()
                        }
                    }
                }
            }
        }
    }
}

/**
 * The solved message once the level is won, or the "fill every cell" hint when every pair
 * is joined but the board is not full. Both are announced by TalkBack as they appear.
 */
@Composable
private fun StatusLine(state: GameBoardUiState) {
    if (!state.isLevelWon) {
        if (state.showFillHint) {
            Text(
                text = stringResource(R.string.fill_every_cell_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        return
    }
    Text(
        text = pluralStringResource(R.plurals.level_solved_moves, state.moves, state.moves),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun RestartConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.restart_confirm_title),
        message = stringResource(R.string.restart_confirm_message),
        confirmLabel = stringResource(UiR.string.restart),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

private const val LANDSCAPE_PANEL_MAX_WIDTH_DP = 260
