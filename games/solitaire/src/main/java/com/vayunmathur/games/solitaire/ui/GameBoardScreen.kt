package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.SolitaireUiState
import com.vayunmathur.games.solitaire.platform.SolitaireActions
import com.vayunmathur.games.solitaire.platform.canKlondikeAutoComplete
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.formatDuration
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth

private val SolitaireCompactHeightBoardMaxWidth = 560.dp
private val SolitaireCompactBoardMaxWidth = 640.dp
private val SolitaireExpandedSevenColMaxWidth = 760.dp
private val SolitaireExpandedEightColMaxWidth = 840.dp
private val SolitaireExpandedTenColMaxWidth = 960.dp
private val BoardContainerPaddingAllowance = 16.dp
private val ActionButtonMinHeight = 48.dp

private fun boardMaxWidthFor(
    mode: GameMode,
    expandedWidth: Boolean,
    compactHeight: Boolean,
): Dp =
    when {
        compactHeight -> SolitaireCompactHeightBoardMaxWidth
        !expandedWidth -> SolitaireCompactBoardMaxWidth
        else ->
            when (mode) {
                GameMode.SPIDER -> SolitaireExpandedTenColMaxWidth
                GameMode.FREECELL -> SolitaireExpandedEightColMaxWidth
                GameMode.KLONDIKE, GameMode.PYRAMID -> SolitaireExpandedSevenColMaxWidth
            }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameBoardScreen(
    state: SolitaireUiState,
    mode: GameMode,
    actions: SolitaireActions,
    onExit: () -> Unit,
    initialConfirmGiveUp: Boolean = false,
) {
    val activeGame =
        when (mode) {
            GameMode.KLONDIKE -> state.klondike?.let { Triple(it.isWon, it.moveCount, it.elapsedSeconds) }
            GameMode.SPIDER -> state.spider?.let { Triple(it.isWon, it.moveCount, it.elapsedSeconds) }
            GameMode.FREECELL -> state.freeCell?.let { Triple(it.isWon, it.moveCount, it.elapsedSeconds) }
            GameMode.PYRAMID -> state.pyramid?.let { Triple(it.isWon, it.moveCount, it.elapsedSeconds) }
        }
    val isWon = activeGame?.first == true
    val moveCount = activeGame?.second ?: 0
    val elapsed = activeGame?.third ?: 0
    val modeName = mode.displayName()
    val timeText = formatDuration(elapsed)
    val timeDescription = "${stringResource(R.string.time)}: $timeText"
    // Wide windows scale by column count (7 / 8 / 10 columns) while short landscape
    // windows keep cards compact so two rows stay reachable without heavy scrolling.
    val boardMaxWidth = boardMaxWidthFor(mode, isExpandedWidth(), isCompactHeight())
    AppScaffold(
        title = modeName,
        actions = {
            Text(
                timeText,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                softWrap = false,
                modifier =
                    Modifier
                        .padding(end = 16.dp)
                        .semantics { contentDescription = timeDescription },
            )
            Text(
                "${stringResource(R.string.moves)}: $moveCount",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(end = 16.dp),
            )
        },
    ) { innerPadding ->
        var confirmGiveUp by rememberSaveable(mode) { mutableStateOf(initialConfirmGiveUp) }
        val giveUp = {
            // Giving up records a loss, so confirm while the game is still
            // winnable; a finished board has nothing left to lose.
            if (!isWon) {
                confirmGiveUp = true
            } else {
                actions.giveUp()
                onExit()
            }
        }
        Box(Modifier.fillMaxSize()) {
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(innerPadding),
                maxWidth = boardMaxWidth + BoardContainerPaddingAllowance,
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 8.dp, end = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GameActionBar(
                        onUndo = { actions.undo() },
                        onGiveUp = giveUp,
                        undoEnabled = state.history.isNotEmpty() && !isWon,
                        modifier =
                            Modifier
                                .align(Alignment.CenterHorizontally)
                                .widthIn(max = boardMaxWidth)
                                .fillMaxWidth(),
                    )
                    when (mode) {
                        GameMode.KLONDIKE ->
                            state.klondike?.let {
                                KlondikeBoard(
                                    it,
                                    actions,
                                    Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .widthIn(max = boardMaxWidth)
                                        .fillMaxWidth(),
                                )
                                // Offering the button locks nothing: the board stays fully
                                // playable. It stays up mid-run as the skip switch (draining
                                // foundations can otherwise hide it under the player's tap),
                                // and any tap on the board mid-run stops the run instead.
                                val autoCompleteRunning by actions.autoCompleteRunning.collectAsState()
                                // Offered only when the run can actually finish (stock draws and
                                // recycles under the pass limit included); keyed on the board, not
                                // the ticking timer.
                                val canAutoComplete =
                                    remember(
                                        it.stock,
                                        it.waste,
                                        it.tableauPiles,
                                        it.foundations,
                                        it.redealsRemaining,
                                        it.drawMode,
                                        it.isWon,
                                    ) { canKlondikeAutoComplete(it) }
                                if (canAutoComplete || autoCompleteRunning) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .align(Alignment.CenterHorizontally)
                                                .semantics { liveRegion = LiveRegionMode.Polite },
                                    ) {
                                        Button(
                                            onClick = { actions.klondikeAutoComplete() },
                                            modifier = Modifier.heightIn(min = ActionButtonMinHeight),
                                        ) {
                                            Text(
                                                stringResource(
                                                    if (autoCompleteRunning) R.string.skip else R.string.auto_complete,
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        GameMode.SPIDER ->
                            state.spider?.let {
                                SpiderBoard(
                                    it,
                                    actions,
                                    Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .widthIn(max = boardMaxWidth)
                                        .fillMaxWidth(),
                                )
                            }
                        GameMode.FREECELL ->
                            state.freeCell?.let {
                                FreeCellBoard(
                                    it,
                                    actions,
                                    Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .widthIn(max = boardMaxWidth)
                                        .fillMaxWidth(),
                                )
                            }
                        GameMode.PYRAMID ->
                            state.pyramid?.let {
                                PyramidBoard(
                                    it,
                                    actions,
                                    Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .widthIn(max = boardMaxWidth)
                                        .fillMaxWidth(),
                                )
                            }
                    }
                }
            }
            // Cards in motion draw above the board and outside its scrolling column.
            CardMotionLayer(actions)
            if (isWon) {
                WinOverlay(
                    elapsedSeconds = elapsed,
                    moveCount = moveCount,
                    onNewGame = { actions.restart() },
                    onBack = onExit,
                )
            }
            if (confirmGiveUp && !isWon) {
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
    }
}
