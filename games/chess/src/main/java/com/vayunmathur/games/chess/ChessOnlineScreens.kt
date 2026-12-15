package com.vayunmathur.games.chess

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.games.chess.data.PieceColor
import com.vayunmathur.games.chess.network.LichessTimeControl
import com.vayunmathur.games.chess.platform.OnlineAuth
import com.vayunmathur.games.chess.platform.OnlineChessUiState
import com.vayunmathur.games.chess.platform.OnlineChessViewModel
import com.vayunmathur.games.chess.platform.OnlineConnection
import com.vayunmathur.games.chess.platform.OnlineLobby
import com.vayunmathur.games.chess.platform.authErrorText
import com.vayunmathur.games.chess.platform.dismissLobbyMessage
import com.vayunmathur.games.chess.platform.onChallengeUsernameChange
import com.vayunmathur.games.chess.platform.selectTimeControl
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconClock
import com.vayunmathur.library.ui.IconFlag
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Messenger
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.util.rememberIsOnline

private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L
private const val TIME_CONTROL_OPTION_COUNT = 4
private const val ONLINE_BOARDSIDE_WIDTH_SHARE = 0.62f
private val LobbyControlMaxWidth = 400.dp

/**
 * The online play tab: Lichess sign-in → lobby (quick seek + challenge) → live game.
 *
 * The game board reuses [BoardGrid], [MovesList] and [PawnPromotionDialog] from
 * [ChessGameScreens.kt] — no second board renderer. State comes from [OnlineChessViewModel]:
 * the lobby reads `auth` + `connection`, the game reads the `Playing` connection. Errors
 * surface on the shared snackbar via [rememberMessenger]; the offline banner comes from
 * [OfflineAware]. Preview entry: [ChessOnlineScreen] (stateless).
 */
@Composable
fun ChessOnlineScreens(viewModel: OnlineChessViewModel) {
    val state by viewModel.uiState.collectAsState()
    OfflineAware {
        when (val connection = state.connection) {
            is OnlineConnection.Playing -> ChessOnlineGameDestination(viewModel, connection.gameId)
            else -> ChessOnlineLobbyDestination(viewModel)
        }
    }
}

/**
 * The `Route.Online` destination: sign-in and the lobby only. The
 * auth-header swap (signed-out CTA / signing-in / signed-in identity)
 * stays in-screen state here, as does seeking/challenging status.
 */
@Composable
internal fun ChessOnlineLobbyDestination(viewModel: OnlineChessViewModel) {
    val state by viewModel.uiState.collectAsState()
    val online by rememberIsOnline()
    val messenger = rememberMessenger()
    OfflineAware {
        LobbyMessages(state = state, viewModel = viewModel, messenger = messenger)
        ChessOnlineLobbyScreen(
            state = state,
            online = online,
            onSignIn = viewModel::signIn,
            onSignOut = viewModel::signOut,
            onSelectTimeControl = viewModel::selectTimeControl,
            onQuickSeek = viewModel::quickSeek,
            onCancelSeek = viewModel::cancelSeek,
            onChallengeUsernameChange = viewModel::onChallengeUsernameChange,
            onChallenge = viewModel::challenge,
        )
    }
}

/**
 * The `Route.OnlineGame` destination for [gameId]: the live board from
 * the ViewModel's Playing connection. A restored destination whose game
 * has not (re)attached yet shows the reconnecting wait instead of the
 * lobby underneath.
 */
@Composable
internal fun ChessOnlineGameDestination(viewModel: OnlineChessViewModel, gameId: String) {
    val state by viewModel.uiState.collectAsState()
    OfflineAware {
        val playing = state.connection as? OnlineConnection.Playing
        if (playing != null && playing.gameId == gameId) {
            ChessOnlineGame(
                state = state,
                playing = playing,
                onSquareClick = viewModel::onSquareClick,
                onSquareDrop = viewModel::onSquareDrop,
                onPromote = viewModel::onPromote,
                onCancelPromotion = viewModel::onCancelPromotion,
                onResignConfirm = viewModel::onResignConfirm,
                onAbortConfirm = viewModel::onAbortConfirm,
                onBackToLobby = viewModel::backToLobby,
            )
        } else {
            AppScaffold(
                title = stringResource(R.string.tab_online),
                isRefreshing = true,
            ) { innerPadding ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(R.string.online_reconnecting),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChessOnlineLobbyScreen(
    state: OnlineChessUiState,
    online: Boolean,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSelectTimeControl: (LichessTimeControl) -> Unit,
    onQuickSeek: () -> Unit,
    onCancelSeek: () -> Unit,
    onChallengeUsernameChange: (String) -> Unit,
    onChallenge: () -> Unit,
) {
    val seeking = state.connection as? OnlineConnection.Seeking
    val challenging = state.connection as? OnlineConnection.Challenging

    AppScaffold(
        title = stringResource(R.string.tab_online),
        isRefreshing = state.auth is OnlineAuth.SigningIn,
    ) { innerPadding ->
        DesktopMaxWidthContainer(Modifier.padding(innerPadding)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (val auth = state.auth) {
                    is OnlineAuth.SignedIn -> SignedInHeader(
                        username = auth.username,
                        onSignOut = onSignOut,
                    )
                    OnlineAuth.SigningIn -> SigningInRow()
                    OnlineAuth.SignedOut -> SignInCta(
                        enabled = online,
                        onSignIn = onSignIn,
                    )
                }
                if (state.auth is OnlineAuth.SignedIn) {
                    TimeControlRow(
                        selected = state.selectedTimeControl,
                        enabled = online && seeking == null && challenging == null,
                        onSelect = onSelectTimeControl,
                    )
                    SeekRow(
                        seeking = seeking,
                        enabled = online && challenging == null,
                        onSeek = onQuickSeek,
                        onCancel = onCancelSeek,
                    )
                    ChallengeRow(
                        username = state.challengeUsername,
                        challenging = challenging,
                        isBusy = seeking != null || challenging != null,
                        enabled = online && seeking == null,
                        onUsernameChange = onChallengeUsernameChange,
                        onChallenge = onChallenge,
                    )
                }
            }
        }
    }
}

/**
 * Posts lobby-scoped transient messages (challenge sent/declined, seek failures) to the shared
 * snackbar and clears them so a recomposition never reposts.
 */
@Composable
private fun LobbyMessages(
    state: OnlineChessUiState,
    viewModel: OnlineChessViewModel,
    messenger: Messenger,
) {
    val matchmakingFailed = stringResource(R.string.online_matchmaking_failed)
    val challengeSentFmt = stringResource(R.string.online_challenge_sent)
    val challengeDeclined = stringResource(R.string.online_challenge_declined)
    val authErrorText = state.authError?.let { viewModel.authErrorText(it) }
    val lobbyError = state.lobbyError
    val lobbyNotice = state.lobbyNotice
    LaunchedEffect(lobbyError, lobbyNotice, authErrorText) {
        val text = when {
            authErrorText != null -> authErrorText
            lobbyError != null -> matchmakingFailed
            lobbyNotice is OnlineLobby.Notice.ChallengeSent ->
                challengeSentFmt.format(lobbyNotice.username)
            lobbyNotice is OnlineLobby.Notice.ChallengeDeclined -> challengeDeclined
            else -> null
        }
        if (text != null) {
            messenger.show(text)
            viewModel.dismissLobbyMessage()
        }
    }
}

@Composable
private fun SignedInHeader(username: String, onSignOut: () -> Unit) {
    Row(
        Modifier
            .widthIn(max = LobbyControlMaxWidth)
            .fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.online_signed_in_as, username),
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        OutlinedButton(onClick = onSignOut) {
            Text(
                stringResource(R.string.online_sign_out),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SigningInRow() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.online_signing_in),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SignInCta(enabled: Boolean, onSignIn: () -> Unit) {
    Button(onClick = onSignIn, enabled = enabled) {
        Text(
            stringResource(R.string.online_sign_in),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TimeControlRow(
    selected: LichessTimeControl,
    enabled: Boolean,
    onSelect: (LichessTimeControl) -> Unit,
) {
    val labels = listOf(
        stringResource(R.string.online_tc_1_0) to LichessTimeControl.BULLET,
        stringResource(R.string.online_tc_3_2) to LichessTimeControl.BLITZ_3_2,
        stringResource(R.string.online_tc_5_3) to LichessTimeControl.RAPID_5_3,
        stringResource(R.string.online_tc_10_0) to LichessTimeControl.RAPID_10_0,
    )
    SingleChoiceSegmentedButtonRow(
        Modifier
            .widthIn(max = LobbyControlMaxWidth)
            .fillMaxWidth()
    ) {
        labels.forEachIndexed { idx, (label, control) ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(idx, TIME_CONTROL_OPTION_COUNT),
                onClick = { onSelect(control) },
                selected = control == selected,
                enabled = enabled,
                label = {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun SeekRow(
    seeking: OnlineConnection.Seeking?,
    enabled: Boolean,
    onSeek: () -> Unit,
    onCancel: () -> Unit,
) {
    if (seeking != null) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.online_seeking, seeking.timeControl.label),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            OutlinedButton(onClick = onCancel) {
                Text(
                    stringResource(R.string.cancel),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else {
        Button(onClick = onSeek, enabled = enabled) {
            Text(
                stringResource(R.string.online_quick_seek),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ChallengeRow(
    username: String,
    challenging: OnlineConnection.Challenging?,
    isBusy: Boolean,
    enabled: Boolean,
    onUsernameChange: (String) -> Unit,
    onChallenge: () -> Unit,
) {
    val canSubmit = enabled && username.isNotBlank()
    Column(
        Modifier
            .widthIn(max = LobbyControlMaxWidth)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = !isBusy,
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(
                onSend = { if (canSubmit) onChallenge() },
            ),
            label = {
                Text(
                    stringResource(R.string.online_challenge_username),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
        if (challenging != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.online_challenge_sent, challenging.username),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Button(onClick = onChallenge, enabled = canSubmit) {
                Text(
                    stringResource(R.string.online_challenge),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Promotion and resign/abort confirmation dialogs for the online game. */
@Composable
private fun GameDialogs(
    playing: OnlineConnection.Playing,
    confirmResign: Boolean,
    confirmAbort: Boolean,
    onPromote: (com.vayunmathur.games.chess.data.PieceType) -> Unit,
    onCancelPromotion: () -> Unit,
    onResignConfirm: () -> Unit,
    onAbortConfirm: () -> Unit,
    onDismissResign: () -> Unit,
    onDismissAbort: () -> Unit,
) {
    if (playing.pendingPromotion != null) {
        PawnPromotionDialog(playing.localColor, onPromote = onPromote, onDismiss = onCancelPromotion)
    }
    if (confirmResign) {
        ConfirmDialog(
            title = stringResource(R.string.online_resign_title),
            confirmLabel = stringResource(R.string.online_resign_confirm),
            onConfirm = onResignConfirm,
            onDismiss = onDismissResign,
            dismissLabel = stringResource(R.string.cancel),
            destructive = true,
        )
    }
    if (confirmAbort) {
        ConfirmDialog(
            title = stringResource(R.string.online_abort_title),
            confirmLabel = stringResource(R.string.online_abort_confirm),
            onConfirm = onAbortConfirm,
            onDismiss = onDismissAbort,
            dismissLabel = stringResource(R.string.cancel),
            destructive = true,
        )
    }
}

/** Compact (portrait) and wide (expanded/landscape) arrangements of the online game content. */
@Composable
private fun GameLayout(
    state: OnlineChessUiState,
    playing: OnlineConnection.Playing,
    onSquareClick: (com.vayunmathur.games.chess.data.Position) -> Unit,
    onSquareDrop: (com.vayunmathur.games.chess.data.Position, com.vayunmathur.games.chess.data.Position) -> Unit,
    onResign: () -> Unit,
    onAbort: () -> Unit,
    onBackToLobby: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val sideBySide = isExpandedWidth() || isCompactHeight() || maxWidth > maxHeight
        if (sideBySide) {
            val boardSide = minOf(maxWidth * ONLINE_BOARDSIDE_WIDTH_SHARE, maxHeight, ChessBoardMaxWidth)
            WideOnlineGameLayout(
                state = state,
                playing = playing,
                boardSide = boardSide,
                onSquareClick = onSquareClick,
                onSquareDrop = onSquareDrop,
                onResign = onResign,
                onAbort = onAbort,
                onBackToLobby = onBackToLobby,
            )
        } else {
            CompactOnlineGameLayout(
                state = state,
                playing = playing,
                onSquareClick = onSquareClick,
                onSquareDrop = onSquareDrop,
                onResign = onResign,
                onAbort = onAbort,
                onBackToLobby = onBackToLobby,
            )
        }
    }
}

@Composable
private fun CompactOnlineGameLayout(
    state: OnlineChessUiState,
    playing: OnlineConnection.Playing,
    onSquareClick: (com.vayunmathur.games.chess.data.Position) -> Unit,
    onSquareDrop: (com.vayunmathur.games.chess.data.Position, com.vayunmathur.games.chess.data.Position) -> Unit,
    onResign: () -> Unit,
    onAbort: () -> Unit,
    onBackToLobby: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = ChessBoardMaxWidth)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            OnlineGameHeader(playing = playing)
            Box(Modifier.widthIn(max = ChessBoardMaxWidth).fillMaxWidth()) {
                OnlineBoardGrid(
                    state = state,
                    playing = playing,
                    onSquareClick = onSquareClick,
                    onSquareDrop = onSquareDrop,
                )
            }
            OnlineGameFooter(
                playing = playing,
                onResign = onResign,
                onAbort = onAbort,
                onBackToLobby = onBackToLobby,
            )
        }
    }
}

@Composable
private fun WideOnlineGameLayout(
    state: OnlineChessUiState,
    playing: OnlineConnection.Playing,
    boardSide: androidx.compose.ui.unit.Dp,
    onSquareClick: (com.vayunmathur.games.chess.data.Position) -> Unit,
    onSquareDrop: (com.vayunmathur.games.chess.data.Position, com.vayunmathur.games.chess.data.Position) -> Unit,
    onResign: () -> Unit,
    onAbort: () -> Unit,
    onBackToLobby: () -> Unit,
) {
    Row(
        Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(boardSide)) {
            OnlineBoardGrid(
                state = state,
                playing = playing,
                onSquareClick = onSquareClick,
                onSquareDrop = onSquareDrop,
            )
        }
        Column(
            Modifier
                .weight(1f, fill = false)
                .widthIn(max = LobbyControlMaxWidth)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            OnlineGameHeader(playing = playing)
            OnlineGameFooter(
                playing = playing,
                onResign = onResign,
                onAbort = onAbort,
                onBackToLobby = onBackToLobby,
            )
        }
    }
}

@Composable
private fun ChessOnlineGame(
    state: OnlineChessUiState,
    playing: OnlineConnection.Playing,
    onSquareClick: (com.vayunmathur.games.chess.data.Position) -> Unit,
    onSquareDrop: (com.vayunmathur.games.chess.data.Position, com.vayunmathur.games.chess.data.Position) -> Unit,
    onPromote: (com.vayunmathur.games.chess.data.PieceType) -> Unit,
    onCancelPromotion: () -> Unit,
    onResignConfirm: () -> Unit,
    onAbortConfirm: () -> Unit,
    onBackToLobby: () -> Unit,
    initialConfirmResign: Boolean = false,
    initialConfirmAbort: Boolean = false,
) {
    var confirmResign by rememberSaveable(playing.gameId) { mutableStateOf(initialConfirmResign) }
    var confirmAbort by rememberSaveable(playing.gameId) { mutableStateOf(initialConfirmAbort) }

    LaunchedEffect(playing.canAbort, playing.resultText) {
        if (!playing.canAbort || playing.resultText != null) confirmAbort = false
        if (playing.resultText != null) confirmResign = false
    }

    GameDialogs(
        playing = playing,
        confirmResign = confirmResign && playing.resultText == null,
        confirmAbort = confirmAbort && playing.canAbort && playing.resultText == null,
        onPromote = onPromote,
        onCancelPromotion = onCancelPromotion,
        onResignConfirm = onResignConfirm,
        onAbortConfirm = onAbortConfirm,
        onDismissResign = { confirmResign = false },
        onDismissAbort = { confirmAbort = false },
    )

    AppScaffold(
        title = playing.opponentName?.let { stringResource(R.string.online_opponent, it) }
            ?: stringResource(R.string.tab_online),
    ) { innerPadding ->
        GameLayout(
            state = state,
            playing = playing,
            onSquareClick = onSquareClick,
            onSquareDrop = onSquareDrop,
            onResign = { confirmResign = true },
            onAbort = { confirmAbort = true },
            onBackToLobby = onBackToLobby,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
        )
    }
}

@Composable
private fun OnlineBoardGrid(
    state: OnlineChessUiState,
    playing: OnlineConnection.Playing,
    onSquareClick: (com.vayunmathur.games.chess.data.Position) -> Unit,
    onSquareDrop: (com.vayunmathur.games.chess.data.Position, com.vayunmathur.games.chess.data.Position) -> Unit,
) {
    BoardGrid(
        board = playing.board,
        selectedPiece = playing.selectedPiece,
        isFlipped = state.isBoardFlipped,
        turn = playing.turn,
        onSquareClick = onSquareClick,
        onSquareDrop = onSquareDrop,
        showLastMove = true,
    )
}

@Composable
private fun OnlineGameHeader(playing: OnlineConnection.Playing) {
    if (playing.reconnecting) {
        Text(
            stringResource(R.string.online_reconnecting),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    ClockRow(playing = playing)
}

@Composable
private fun OnlineGameFooter(
    playing: OnlineConnection.Playing,
    onResign: () -> Unit,
    onAbort: () -> Unit,
    onBackToLobby: () -> Unit,
) {
    MovesList(moves = playing.board.moves, turn = playing.turn)
    playing.resultText?.let {
        Text(
            it,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Button(onClick = onBackToLobby) {
            Text(
                stringResource(R.string.online_back_to_lobby),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } ?: GameEndBar(
        canAbort = playing.canAbort,
        onResign = onResign,
        onAbort = onAbort,
    )
}

/** Display-only clocks (v1): no local ticking, values come from the last `gameState`. */
@Composable
private fun ClockRow(playing: OnlineConnection.Playing) {
    val white = playing.whiteClockMs
    val black = playing.blackClockMs
    if (white == null && black == null) return
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClockCell(
            label = stringResource(R.string.color_white),
            millis = white,
            active = playing.turn == PieceColor.WHITE,
        )
        IconClock()
        ClockCell(
            label = stringResource(R.string.color_black),
            millis = black,
            active = playing.turn == PieceColor.BLACK,
        )
    }
}

@Composable
private fun ClockCell(label: String, millis: Long?, active: Boolean) {
    Text(
        "$label ${millis?.let(::formatClock) ?: "--:--"}",
        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** `m:ss`, prefixing `0:` urgency under 10 s. `null`/negative never reach here (row hides). */
private fun formatClock(millis: Long): String {
    val totalSeconds = millis / MILLIS_PER_SECOND
    val minutes = totalSeconds / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

@Composable
private fun GameEndBar(canAbort: Boolean, onResign: () -> Unit, onAbort: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (canAbort) {
            OutlinedButton(onClick = onAbort) {
                Text(
                    stringResource(R.string.online_abort_confirm),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        OutlinedButton(onClick = onResign) {
            IconFlag()
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.online_resign_confirm),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Stateless online screen for previews: lobby vs game is driven by [OnlineChessUiState]
 * (same shape the ViewModel exposes) with no-op actions. No ViewModel, no network.
 */
@Composable
fun ChessOnlineScreen(
    state: OnlineChessUiState,
    initialConfirmResign: Boolean = false,
    initialConfirmAbort: Boolean = false,
) {
    val online = true
    OfflineAware {
        when (val connection = state.connection) {
            is OnlineConnection.Playing -> ChessOnlineGame(
                state = state,
                playing = connection,
                onSquareClick = {},
                onSquareDrop = { _, _ -> },
                onPromote = {},
                onCancelPromotion = {},
                onResignConfirm = {},
                onAbortConfirm = {},
                onBackToLobby = {},
                initialConfirmResign = initialConfirmResign,
                initialConfirmAbort = initialConfirmAbort,
            )
            else -> ChessOnlineLobbyScreen(
                state = state,
                online = online,
                onSignIn = {},
                onSignOut = {},
                onSelectTimeControl = {},
                onQuickSeek = {},
                onCancelSeek = {},
                onChallengeUsernameChange = {},
                onChallenge = {},
            )
        }
    }
}

