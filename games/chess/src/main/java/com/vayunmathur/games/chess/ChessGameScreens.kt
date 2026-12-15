package com.vayunmathur.games.chess

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.vayunmathur.games.chess.data.PieceColor
import com.vayunmathur.games.chess.util.ChessAchievementsManager
import com.vayunmathur.games.chess.util.ChessActions
import com.vayunmathur.games.chess.util.ChessUiState
import com.vayunmathur.games.chess.util.ChessViewModel
import com.vayunmathur.games.chess.util.Difficulty
import com.vayunmathur.games.chess.util.GameMode
import com.vayunmathur.games.chess.util.GameResult
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconGameCenterTrophy
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.AchievementsManager
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Board cap + moves/history panel width for the expanded (>=840dp) game layout. */
internal val ChessBoardMaxWidth = 560.dp
internal val ChessSidePanelWidth = 300.dp

private const val NEW_GAME_DIALOG_WIDTH_FRACTION = 0.9f
private val NewGameDialogMaxWidth = 560.dp
private const val DIFFICULTY_OPTION_COUNT = 4
private const val COLOR_OPTION_COUNT = 2
private const val FAST_WIN_MAX_MOVES = 40

/**
 * The new-game picker.
 *
 * [aiAvailable] defaults true so the store-listing preview renders the full dialog. On a real
 * device it comes from [ChessViewModel.aiAvailable], and the AI button is hidden rather than
 * disabled when the model cannot run: a mode that can never move is not worth explaining.
 */
@Composable
fun NewGameDialog(
    onNewGame: (GameMode) -> Unit,
    onDismiss: () -> Unit = {},
    aiAvailable: Boolean = true,
    initialShowAiSettings: Boolean = false,
) {
    var showAiSettings by rememberSaveable { mutableStateOf(initialShowAiSettings) }

    if (showAiSettings) {
        AiSettingsDialog(
            onStart = { color, difficulty -> onNewGame(GameMode.VsAI(color, difficulty)) },
            onDismiss = { showAiSettings = false },
        )
    } else {
        NewGameChoiceDialog(
            onNewGame = onNewGame,
            onDismiss = onDismiss,
            aiAvailable = aiAvailable,
            onShowAiSettings = { showAiSettings = true },
        )
    }
}

@Composable
private fun AiSettingsDialog(
    onStart: (PieceColor, Difficulty) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedColor by rememberSaveable { mutableStateOf(PieceColor.WHITE) }
    var selectedDifficulty by rememberSaveable { mutableStateOf(Difficulty.INTERMEDIATE) }
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        modifier = Modifier
            .widthIn(max = NewGameDialogMaxWidth)
            .fillMaxWidth(NEW_GAME_DIALOG_WIDTH_FRACTION),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.start_new_game)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.play_as),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    ColorPicker(selectedColor = selectedColor, onSelect = { selectedColor = it })
                }
                Spacer(Modifier.height(16.dp))
                DifficultyPicker(selectedDifficulty = selectedDifficulty, onSelect = { selectedDifficulty = it })
            }
        },
        confirmButton = {
            Button(onClick = { onStart(selectedColor, selectedDifficulty) }) {
                Text(
                    stringResource(R.string.start_game),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun ColorPicker(
    selectedColor: PieceColor,
    onSelect: (PieceColor) -> Unit,
) {
    SingleChoiceSegmentedButtonRow {
        val colorLabels = listOf(
            stringResource(R.string.color_white),
            stringResource(R.string.color_black)
        )
        PieceColor.entries.zip(colorLabels)
            .forEachIndexed { idx, (value, label) ->
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(idx, COLOR_OPTION_COUNT),
                    onClick = { onSelect(value) },
                    selected = selectedColor == value,
                    label = {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
    }
}

@Composable
private fun DifficultyPicker(
    selectedDifficulty: Difficulty,
    onSelect: (Difficulty) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        val difficultyLabels = listOf(
            stringResource(R.string.easy),
            stringResource(R.string.medium),
            stringResource(R.string.hard),
            stringResource(R.string.difficulty_master)
        )
        Difficulty.entries.zip(difficultyLabels)
            .forEachIndexed { idx, (value, label) ->
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(idx, DIFFICULTY_OPTION_COUNT),
                    onClick = { onSelect(value) },
                    selected = selectedDifficulty == value,
                    label = {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
    }
}

@Composable
private fun NewGameChoiceDialog(
    onNewGame: (GameMode) -> Unit,
    onDismiss: () -> Unit,
    aiAvailable: Boolean,
    onShowAiSettings: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.new_game)) },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Button(onClick = { onNewGame(GameMode.TwoPlayer) }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.two_player_local),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (aiAvailable) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = onShowAiSettings,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(R.string.human_vs_ai),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/** Binds [ChessViewModel] to the stateless [ChessGameScreen] and drives the achievements. */
@Composable
fun ChessGame(
    viewModel: ChessViewModel,
    onNewGame: () -> Unit,
    onOpenGameCenter: () -> Unit,
    achievementsManager: AchievementsManager
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(Unit) { viewModel.restoreInProgress() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.saveInProgress() }

    MoveAchievements(state = uiState, achievementsManager = achievementsManager)
    WinAchievements(state = uiState, viewModel = viewModel, achievementsManager = achievementsManager)

    ChessGameScreen(
        state = uiState,
        actions = viewModel,
        onNewGame = onNewGame,
        onOpenGameCenter = onOpenGameCenter
    )
}

@Composable
private fun MoveAchievements(
    state: ChessUiState,
    achievementsManager: AchievementsManager,
) {
    LaunchedEffect(state.board.lastMove) {
        val lastMove = state.board.lastMove ?: return@LaunchedEffect
        // The engine's replies land in the same board state as the human's moves, so credit the
        // move only when the side that made it is the one the player is sitting on.
        val playedByPlayer = when (val mode = state.gameMode) {
            is GameMode.VsAI -> lastMove.piece.color == mode.playerColor
            GameMode.TwoPlayer -> true
        }
        if (!playedByPlayer) return@LaunchedEffect
        if (lastMove.isCastling) {
            achievementsManager.onAchievementUnlocked("castled")
        }
        if (lastMove.promotedTo != null) {
            achievementsManager.onAchievementUnlocked("promoted")
        }
    }
}

@Composable
private fun WinAchievements(
    state: ChessUiState,
    viewModel: ChessViewModel,
    achievementsManager: AchievementsManager,
) {
    val context = LocalContext.current
    LaunchedEffect(state.gameResult) {
        // Drive achievements off the typed game result, not the localized status text, so they
        // work in every locale. Only a checkmate counts as a "win"; draws unlock nothing here.
        val result = state.gameResult as? GameResult.Checkmate ?: return@LaunchedEffect
        val mode = state.gameMode
        val playerWins = when (mode) {
            is GameMode.VsAI -> result.winner == mode.playerColor
            GameMode.TwoPlayer -> true // local play: the side that delivered mate is "the player"
        }

        if (playerWins) {
            recordWin(state, mode, viewModel, achievementsManager, context)
        }
    }
}

private suspend fun recordWin(
    state: ChessUiState,
    mode: GameMode,
    viewModel: ChessViewModel,
    achievementsManager: AchievementsManager,
    context: android.content.Context,
) {
    achievementsManager.onAchievementUnlocked("first_mate")

    if (state.board.moves.size <= FAST_WIN_MAX_MOVES) {
        achievementsManager.onAchievementUnlocked("won_fast")
    }

    if (mode is GameMode.VsAI && mode.difficulty >= Difficulty.ADVANCED) {
        achievementsManager.onAchievementUnlocked("win_vs_ai_hard")
    }

    // Only tick the persistent win counter once per game. This effect re-runs when the
    // Game screen re-enters composition (e.g. returning from the achievements screen), and
    // the outcome is still a win, so without this guard the count would climb each time.
    if (viewModel.claimWinScoring()) {
        val ds = DataStoreUtils.getInstance(context)
        val currentWins = (ds.getLong("chess_wins_count") ?: 0L) + 1
        ds.setLong("chess_wins_count", currentWins)
        achievementsManager.onProgressUpdated("win_10", currentWins.toInt())
        achievementsManager.onProgressUpdated("win_50", currentWins.toInt())
    }
}

/**
 * The play screen, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 * Nothing here touches the model; the engine is only ever reached through the ViewModel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChessGameScreen(
    state: ChessUiState,
    actions: ChessActions,
    onNewGame: () -> Unit,
    onOpenGameCenter: () -> Unit
) {
    if (state.board.promotionPosition != null) {
        PawnPromotionDialog(state.turn, onPromote = actions::onPromote, onDismiss = actions::onCancelPromotion)
    }

    // No title: the tab is already identified by the bottom bar, so the app bar exists only to
    // hold the achievements button.
    AppScaffold(
        title = {},
        actions = {
            IconButton(onClick = onOpenGameCenter) {
                IconGameCenterTrophy(stringResource(R.string.achievements))
            }
        },
    ) { innerPadding ->
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Read in this scope: BoxWithConstraintsScope members are not reachable by implicit
            // receiver from inside the Row/Column lambdas below.
            val fullSide = minOf(maxWidth, maxHeight)
            // Expanded windows (>=840dp) get the side-panel treatment gated on the width
            // class, not orientation: the board is capped and centred with the
            // moves/history panel beside it, and the board itself never splits.
            // Smaller windows keep the orientation-based layout below.
            if (isExpandedWidth()) {
                ExpandedGameLayout(state = state, actions = actions, onNewGame = onNewGame)
            } else if (maxWidth > maxHeight) {
                LandscapeGameLayout(
                    state = state,
                    actions = actions,
                    onNewGame = onNewGame,
                    boardSide = fullSide
                )
            } else {
                PortraitGameLayout(state = state, actions = actions, onNewGame = onNewGame)
            }
        }
    }
}

@Composable
private fun GameBoardGrid(
    state: ChessUiState,
    actions: ChessActions,
) {
    BoardGrid(
        board = state.board,
        selectedPiece = state.selectedPiece,
        isFlipped = state.isBoardFlipped,
        turn = state.turn,
        onSquareClick = actions::onSquareClick,
        onSquareDrop = actions::onSquareDrop,
        // Without it the AI's reply just appears half a second later with nothing to say
        // which piece moved; the online board already shows it.
        showLastMove = true,
    )
}

@Composable
private fun GameSidePanel(
    state: ChessUiState,
    onNewGame: () -> Unit,
) {
    CapturedPiecesRow(state.board.capturedByBlack)
    MovesList(moves = state.board.moves, turn = state.turn)
    CapturedPiecesRow(state.board.capturedByWhite)
    Spacer(modifier = Modifier.height(16.dp))
    Button(onClick = onNewGame) {
        Text(stringResource(R.string.new_game))
    }
    if (state.gameStatus != null || state.gameMode is GameMode.VsAI) {
        Spacer(modifier = Modifier.height(16.dp))
    }
    GameStatusLine(state)
}

/**
 * The status line under the board: the game result / "Check!" text, or, while the AI is working
 * out its reply, a small "Thinking..." indicator so taps that are ignored during the AI's turn
 * have a visible reason.
 *
 * Against the AI the line keeps one status line's height reserved at all times (an invisible
 * placeholder sized like the status text), so the indicator coming and going never resizes the
 * portrait board above it. Two-player games keep the old show-only-when-set behaviour.
 */
@Composable
private fun GameStatusLine(state: ChessUiState) {
    val liveStatusModifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    if (state.gameMode !is GameMode.VsAI) {
        state.gameStatus?.let { StatusText(it, liveStatusModifier) }
        return
    }
    Box(contentAlignment = Alignment.Center) {
        StatusText(" ", Modifier.alpha(0f).clearAndSetSemantics { })
        if (state.aiThinking) {
            AiThinkingIndicator()
        } else {
            state.gameStatus?.let { StatusText(it, liveStatusModifier) }
        }
    }
}

@Composable
private fun StatusText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier,
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun AiThinkingIndicator() {
    Row(
        Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.ai_thinking),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ExpandedGameLayout(
    state: ChessUiState,
    actions: ChessActions,
    onNewGame: () -> Unit,
) {
    Row(
        Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(minOf(maxWidth, maxHeight, ChessBoardMaxWidth))) {
                GameBoardGrid(state = state, actions = actions)
            }
        }
        Column(
            Modifier
                .width(ChessSidePanelWidth)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            GameSidePanel(state = state, onNewGame = onNewGame)
        }
    }
}

@Composable
private fun LandscapeGameLayout(
    state: ChessUiState,
    actions: ChessActions,
    onNewGame: () -> Unit,
    boardSide: Dp,
) {
    Row(
        Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(boardSide)) {
            GameBoardGrid(state = state, actions = actions)
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            GameSidePanel(state = state, onNewGame = onNewGame)
        }
    }
}

@Composable
private fun PortraitGameLayout(
    state: ChessUiState,
    actions: ChessActions,
    onNewGame: () -> Unit,
) {
    // Everything except the board is laid out at its own height, so the New Game button
    // is always on screen; the board takes what is left over and shrinks instead. A
    // fixed full-width board plus this much chrome overflows the screen at large
    // display or font sizes, which used to push the button out of reach entirely.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = ChessBoardMaxWidth)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CapturedPiecesRow(state.board.capturedByBlack)
            MovesList(moves = state.board.moves, turn = state.turn)
            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(minOf(maxWidth, maxHeight, ChessBoardMaxWidth))) {
                    GameBoardGrid(state = state, actions = actions)
                }
            }
            CapturedPiecesRow(state.board.capturedByWhite)
            Button(onClick = onNewGame) {
                Text(stringResource(R.string.new_game))
            }

            GameStatusLine(state)
        }
    }
}

@Composable
fun rememberAchievementsManager(): AchievementsManager? {
    val context = LocalContext.current
    val state = produceState<AchievementsManager?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) {
            val json = context.assets.open("achievements.json").bufferedReader().use { it.readText() }
            ChessAchievementsManager(context, json)
        }
    }
    return state.value
}
