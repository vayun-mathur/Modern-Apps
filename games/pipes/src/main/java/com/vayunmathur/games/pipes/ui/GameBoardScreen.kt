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
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.WindowWidthClass
import com.vayunmathur.library.ui.currentWindowWidthClass
import com.vayunmathur.library.ui.game.LevelPickerBox
import com.vayunmathur.library.ui.game.MovesBox
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.paneContentMargin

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
    initialShowRestartConfirm: Boolean = false,
) {
    var showRestartConfirm by rememberSaveable(state.levelData.id) { mutableStateOf(initialShowRestartConfirm) }
    if (showRestartConfirm && state.canUndo && !state.isLevelWon) {
        RestartConfirmDialog(
            onConfirm = { actions.onRestart() },
            onDismiss = { showRestartConfirm = false },
        )
    }
    val widthClass = currentWindowWidthClass()
    val compactHeight = isCompactHeight()
    val contentMargin = paneContentMargin()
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
                GameActionButtons(
                    state = state,
                    onUndo = actions::onUndo,
                    onRequestRestart = { showRestartConfirm = true },
                    onLevelChange = onLevelChange,
                    onBackToPacks = onBackToPacks,
                )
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
            BoxWithConstraints(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(horizontal = contentMargin, vertical = 16.dp),
            ) {
                val sideBySide =
                    maxWidth > maxHeight ||
                        widthClass == WindowWidthClass.Expanded ||
                        compactHeight
                val isWidePanel = widthClass == WindowWidthClass.Expanded || maxWidth >= WIDE_LAYOUT_MIN_DP.dp
                if (sideBySide) {
                    SideBySideGameLayout(
                        isWidePanel = isWidePanel,
                        board = board,
                        infoBoxes = infoBoxes,
                        status = status,
                        actionButtons = actionButtons,
                    )
                } else {
                    StackedGameLayout(
                        board = board,
                        infoBoxes = infoBoxes,
                        status = status,
                        actionButtons = actionButtons,
                    )
                }
            }
        }
    }
}

@Composable
private fun SideBySideGameLayout(
    isWidePanel: Boolean,
    board: @Composable (Modifier) -> Unit,
    infoBoxes: @Composable () -> Unit,
    status: @Composable () -> Unit,
    actionButtons: @Composable () -> Unit,
) {
    val panelModifier =
        if (isWidePanel) {
            Modifier.widthIn(min = WIDE_PANEL_MIN_WIDTH_DP.dp, max = WIDE_PANEL_MAX_WIDTH_DP.dp)
        } else {
            Modifier.widthIn(max = LANDSCAPE_PANEL_MAX_WIDTH_DP.dp)
        }
    DesktopMaxWidthContainer(
        maxWidth = GAME_WIDE_MAX_WIDTH_DP.dp,
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(if (isWidePanel) 24.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                board(Modifier.fillMaxSize())
            }
            Column(
                modifier = panelModifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                infoBoxes()
                status()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actionButtons() }
            }
        }
    }
}

@Composable
private fun StackedGameLayout(
    board: @Composable (Modifier) -> Unit,
    infoBoxes: @Composable () -> Unit,
    status: @Composable () -> Unit,
    actionButtons: @Composable () -> Unit,
) {
    DesktopMaxWidthContainer(
        maxWidth = DesktopContentMaxWidth,
        contentAlignment = Alignment.Center,
    ) {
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

@Composable
private fun GameActionButtons(
    state: GameBoardUiState,
    onUndo: () -> Unit,
    onRequestRestart: () -> Unit,
    onLevelChange: (Int) -> Unit,
    onBackToPacks: () -> Unit,
) {
    if (!state.isLevelWon) {
        Button(
            onClick = onUndo,
            enabled = state.canUndo,
        ) {
            Text(
                text = stringResource(R.string.undo),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Button(
            onClick = onRequestRestart,
            enabled = state.canUndo,
        ) {
            Text(
                text = stringResource(R.string.restart),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else if (state.levelIndex < state.maxLevelIndex) {
        Button(
            onClick = { onLevelChange(state.levelIndex + 1) },
        ) {
            Text(
                text = stringResource(R.string.next_level),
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
        confirmLabel = stringResource(R.string.restart),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

private const val LANDSCAPE_PANEL_MAX_WIDTH_DP = 260
private const val WIDE_PANEL_MIN_WIDTH_DP = 240
private const val WIDE_PANEL_MAX_WIDTH_DP = 320
private const val WIDE_LAYOUT_MIN_DP = 840
private const val GAME_WIDE_MAX_WIDTH_DP = 1120
