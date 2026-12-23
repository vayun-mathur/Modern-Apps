package com.vayunmathur.games.chess

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.chess.data.Board
import com.vayunmathur.games.chess.data.LearnLevel
import com.vayunmathur.games.chess.data.LearnShape
import com.vayunmathur.games.chess.data.LearnStage
import com.vayunmathur.games.chess.data.Piece
import com.vayunmathur.games.chess.data.PieceColor
import com.vayunmathur.games.chess.data.PieceType
import com.vayunmathur.games.chess.data.square
import com.vayunmathur.games.chess.network.LichessTimeControl
import com.vayunmathur.games.chess.platform.OnlineAuth
import com.vayunmathur.games.chess.platform.OnlineChessUiState
import com.vayunmathur.games.chess.platform.OnlineConnection
import com.vayunmathur.games.chess.util.ChessActions
import com.vayunmathur.games.chess.util.ChessUiState
import com.vayunmathur.games.chess.util.Difficulty
import com.vayunmathur.games.chess.util.GameMode
import com.vayunmathur.games.chess.util.LearnStatus
import com.vayunmathur.games.chess.util.LearnUiState
import com.vayunmathur.games.chess.util.PuzzleActions
import com.vayunmathur.games.chess.util.PuzzleDifficulty
import com.vayunmathur.games.chess.util.PuzzleStatus
import com.vayunmathur.games.chess.util.PuzzleUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Non-store screenshot previews (`group = "translate"`) for red-box string coverage
 * in `metadata_data/photos/games-chess/strings.json`. Covers dialogs, game-over outcomes,
 * puzzle states, Learn stages/dialogs, online lobby/game/confirm dialogs, and snackbars.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-ai-settings", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90AiSettings() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
            NewGameDialog(onNewGame = {}, initialShowAiSettings = true)
        }
    }

    @PreviewTest
    @Preview(name = "91-pawn-promotion", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91PawnPromotion() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(
                    board = promotionBoard,
                    turn = PieceColor.WHITE,
                ),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-game-check", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92GameCheck() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(
                    board = fullCapturedCheckBoard,
                    turn = PieceColor.BLACK,
                    gameStatus = stringResource(R.string.check),
                ),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-ai-thinking", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93AiThinking() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(
                    board = openingBoard,
                    gameMode = GameMode.VsAI(PieceColor.WHITE, Difficulty.INTERMEDIATE),
                    turn = PieceColor.BLACK,
                    aiThinking = true,
                ),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-white-wins", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94WhiteWins() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(
                    board = whiteMateBoard,
                    turn = PieceColor.BLACK,
                    gameStatus = stringResource(R.string.white_wins),
                ),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-black-wins", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95BlackWins() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(
                    board = blackMateBoard,
                    turn = PieceColor.WHITE,
                    gameStatus = stringResource(R.string.black_wins),
                ),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-stalemate", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96Stalemate() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(
                    board = stalemateBoard,
                    turn = PieceColor.BLACK,
                    gameStatus = stringResource(R.string.stalemate),
                ),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-draw-insufficient-material", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97DrawInsufficientMaterial() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(
                    board = insufficientMaterialBoard,
                    turn = PieceColor.WHITE,
                    gameStatus = stringResource(R.string.draw_insufficient_material),
                ),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-draw-fivefold-repetition", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98DrawFivefoldRepetition() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(
                    board = openingBoard,
                    turn = PieceColor.WHITE,
                    gameStatus = stringResource(R.string.draw_fivefold_repetition),
                ),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-draw-75-move", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DrawSeventyFiveMove() {
        DynamicTheme(darkTheme = true) {
            ChessGameScreen(
                state = ChessUiState(
                    board = insufficientMaterialBoard,
                    turn = PieceColor.BLACK,
                    gameStatus = stringResource(R.string.draw_seventy_five_move),
                ),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "901-puzzle-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview901PuzzleFailed() {
        DynamicTheme(darkTheme = true) {
            PuzzleBoardScreen(
                state = PuzzleUiState(
                    board = openingBoard,
                    playerColor = PieceColor.BLACK,
                    rating = 1650,
                    solutionIndex = 1,
                    status = PuzzleStatus.Failed,
                    difficulty = PuzzleDifficulty.HARD,
                ),
                actions = PuzzleActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "902-puzzle-solved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview902PuzzleSolved() {
        DynamicTheme(darkTheme = true) {
            PuzzleBoardScreen(
                state = PuzzleUiState(
                    board = whiteMateBoard,
                    playerColor = PieceColor.WHITE,
                    rating = 1240,
                    solutionIndex = 2,
                    status = PuzzleStatus.Solved,
                    difficulty = PuzzleDifficulty.MEDIUM,
                ),
                actions = PuzzleActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "903-puzzle-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview903PuzzleLoading() {
        DynamicTheme(darkTheme = true) {
            PuzzleBoardScreen(
                state = PuzzleUiState(
                    board = Board.initialState,
                    playerColor = PieceColor.WHITE,
                    rating = 1200,
                    status = PuzzleStatus.Loading,
                    difficulty = PuzzleDifficulty.EASY,
                ),
                actions = PuzzleActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "904-learn-stage-intro", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview904LearnStageIntro() {
        DynamicTheme(darkTheme = true) {
            LearnStageBoardScreen(
                ui = sampleLearnUiState(
                    levelIndex = 2,
                    status = LearnStatus.Playing,
                    stageStars = listOf(3, 2, 0, 0, 0),
                ),
                showIntro = true,
                nextTitle = "The Bishop",
            )
        }
    }

    @PreviewTest
    @Preview(name = "905-learn-level-completed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview905LearnLevelCompleted() {
        DynamicTheme(darkTheme = true) {
            LearnStageBoardScreen(
                ui = sampleLearnUiState(
                    levelIndex = 1,
                    status = LearnStatus.Completed,
                    starsEarned = 3,
                    stageStars = listOf(3, 3, 0, 0, 0),
                ),
                showIntro = false,
                nextTitle = "The Bishop",
            )
        }
    }

    @PreviewTest
    @Preview(name = "906-learn-stage-complete", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview906LearnStageComplete() {
        DynamicTheme(darkTheme = true) {
            LearnStageBoardScreen(
                ui = sampleLearnUiState(
                    levelIndex = 4,
                    status = LearnStatus.Completed,
                    starsEarned = 3,
                    stageScore = 350,
                    stageStars = listOf(3, 3, 2, 3, 3),
                ),
                showIntro = false,
                nextTitle = "The Bishop",
            )
        }
    }

    @PreviewTest
    @Preview(name = "907-online-signed-out", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview907OnlineSignedOut() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(stringResource(R.string.online_sign_in_failed)) {
                ChessOnlineScreen(
                    state = OnlineChessUiState(auth = OnlineAuth.SignedOut),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "908-online-signing-in", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview908OnlineSigningIn() {
        DynamicTheme(darkTheme = true) {
            ChessOnlineScreen(
                state = OnlineChessUiState(auth = OnlineAuth.SigningIn),
            )
        }
    }

    @PreviewTest
    @Preview(name = "909-online-auth-expired", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview909OnlineAuthExpired() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(stringResource(R.string.online_auth_expired)) {
                ChessOnlineScreen(
                    state = OnlineChessUiState(auth = OnlineAuth.SignedOut),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "910-online-lobby", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview910OnlineLobby() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(stringResource(R.string.online_matchmaking_failed)) {
                ChessOnlineScreen(
                    state = OnlineChessUiState(
                        auth = OnlineAuth.SignedIn("alice"),
                        challengeUsername = "bob",
                        connection = OnlineConnection.Idle,
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "911-online-seeking", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview911OnlineSeeking() {
        DynamicTheme(darkTheme = true) {
            ChessOnlineScreen(
                state = OnlineChessUiState(
                    auth = OnlineAuth.SignedIn("alice"),
                    connection = OnlineConnection.Seeking(LichessTimeControl.BLITZ_3_2),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "912-online-challenging", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview912OnlineChallenging() {
        DynamicTheme(darkTheme = true) {
            ChessOnlineScreen(
                state = OnlineChessUiState(
                    auth = OnlineAuth.SignedIn("alice"),
                    challengeUsername = "bob",
                    connection = OnlineConnection.Challenging("bob"),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "913-online-challenge-declined", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview913OnlineChallengeDeclined() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(stringResource(R.string.online_challenge_declined)) {
                ChessOnlineScreen(
                    state = OnlineChessUiState(
                        auth = OnlineAuth.SignedIn("alice"),
                        challengeUsername = "bob",
                        connection = OnlineConnection.Idle,
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "914-online-game-abort", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview914OnlineGameAbort() {
        DynamicTheme(darkTheme = true) {
            ChessOnlineScreen(
                state = OnlineChessUiState(
                    auth = OnlineAuth.SignedIn("alice"),
                    connection = OnlineConnection.Playing(
                        gameId = "g1",
                        localColor = PieceColor.WHITE,
                        opponentName = "bob",
                        board = Board.initialState,
                        whiteClockMs = 180_000L,
                        blackClockMs = 180_000L,
                        reconnecting = true,
                    ),
                ),
                initialConfirmAbort = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "915-online-game-resign", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview915OnlineGameResign() {
        DynamicTheme(darkTheme = true) {
            ChessOnlineScreen(
                state = OnlineChessUiState(
                    auth = OnlineAuth.SignedIn("alice"),
                    connection = OnlineConnection.Playing(
                        gameId = "g1",
                        localColor = PieceColor.WHITE,
                        opponentName = "bob",
                        board = openingBoard,
                        whiteClockMs = 142_000L,
                        blackClockMs = 155_000L,
                    ),
                ),
                initialConfirmResign = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "916-online-move-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview916OnlineMoveFailed() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(stringResource(R.string.online_move_failed)) {
                ChessOnlineScreen(
                    state = OnlineChessUiState(
                        auth = OnlineAuth.SignedIn("alice"),
                        connection = OnlineConnection.Playing(
                            gameId = "g1",
                            localColor = PieceColor.WHITE,
                            opponentName = "bob",
                            board = openingBoard,
                            whiteClockMs = 142_000L,
                            blackClockMs = 155_000L,
                            reconnecting = true,
                        ),
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "917-online-result-win", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview917OnlineResultWin() {
        OnlineResultPreview(stringResource(R.string.online_result_win))
    }

    @PreviewTest
    @Preview(name = "918-online-result-loss", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview918OnlineResultLoss() {
        OnlineResultPreview(stringResource(R.string.online_result_loss))
    }

    @PreviewTest
    @Preview(name = "919-online-result-draw", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview919OnlineResultDraw() {
        OnlineResultPreview(stringResource(R.string.online_result_draw))
    }

    @PreviewTest
    @Preview(name = "920-online-result-resigned", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview920OnlineResultResigned() {
        OnlineResultPreview(stringResource(R.string.online_result_resigned))
    }

    @PreviewTest
    @Preview(name = "921-online-result-opponent-resigned", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview921OnlineResultOpponentResigned() {
        OnlineResultPreview(stringResource(R.string.online_result_opponent_resigned))
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "922-king-pieces", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview922KingPieces() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = {}) { pad ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(pad),
                    contentAlignment = Alignment.Center,
                ) {
                    Card {
                        Row(
                            Modifier.padding(24.dp),
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ChessPiece(Piece(PieceType.KING, PieceColor.WHITE), size = 64.dp)
                            ChessPiece(Piece(PieceType.KING, PieceColor.BLACK), size = 64.dp)
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "923-learn-level-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview923LearnLevelFailed() {
        DynamicTheme(darkTheme = true) {
            LearnStageBoardScreen(
                ui = sampleLearnUiState(
                    levelIndex = 1,
                    status = LearnStatus.Failed,
                    stageStars = listOf(3, 0, 0, 0, 0),
                ),
                showIntro = false,
                nextTitle = "The Bishop",
            )
        }
    }

    @Composable
    private fun OnlineResultPreview(resultText: String) {
        DynamicTheme(darkTheme = true) {
            ChessOnlineScreen(
                state = OnlineChessUiState(
                    auth = OnlineAuth.SignedIn("alice"),
                    connection = OnlineConnection.Playing(
                        gameId = "g1",
                        localColor = PieceColor.WHITE,
                        opponentName = "bob",
                        board = openingBoard,
                        whiteClockMs = 95_000L,
                        blackClockMs = 42_000L,
                        resultText = resultText,
                    ),
                ),
            )
        }
    }

    @Composable
    private fun WithSnackbar(message: String, content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize()) {
            content()
            Snackbar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp),
            ) {
                Text(message)
            }
        }
    }

    private fun sampleLearnUiState(
        levelIndex: Int,
        status: LearnStatus,
        starsEarned: Int = 0,
        stageScore: Int = 120,
        stageStars: List<Int> = listOf(3, 2, 0, 0, 0),
    ): LearnUiState {
        val level = LearnLevel(
            goal = "Grab all the stars!",
            fen = "8/8/8/4R3/8/8/8/8 w - - 0 1",
            goalType = "apples",
            nbMoves = 2,
            apples = "e7 a5",
            shapes = listOf(LearnShape(orig = "e5", dest = "e7", brush = "green")),
        )
        val stage = LearnStage(
            id = 1,
            key = "rook",
            title = "The Rook",
            subtitle = "It moves in straight lines",
            intro = "The rook is a powerful piece. Are you ready to command it?",
            complete = "Congratulations! You have successfully mastered the rook.",
            levels = List(5) { level },
        )
        return LearnUiState(
            stage = stage,
            levelIndex = levelIndex,
            level = level,
            board = Board.fromFen(level.fen),
            playerColor = PieceColor.WHITE,
            apples = setOf(square("e7"), square("a5")),
            shapes = level.shapes,
            status = status,
            starsEarned = starsEarned,
            stageScore = stageScore,
            stageStars = stageStars,
        )
    }

    private val openingBoard: Board = listOf(
        "e2" to "e4", "e7" to "e5",
        "g1" to "f3", "b8" to "c6",
        "f1" to "c4", "f8" to "c5",
    ).fold(Board.initialState) { b, (from, to) -> b.movePiece(square(from), square(to)) }

    private val allNonKingWhite: List<Piece> = listOf(
        Piece(PieceType.QUEEN, PieceColor.WHITE),
        Piece(PieceType.ROOK, PieceColor.WHITE),
        Piece(PieceType.BISHOP, PieceColor.WHITE),
        Piece(PieceType.KNIGHT, PieceColor.WHITE),
        Piece(PieceType.PAWN, PieceColor.WHITE),
    )

    private val allNonKingBlack: List<Piece> = listOf(
        Piece(PieceType.QUEEN, PieceColor.BLACK),
        Piece(PieceType.ROOK, PieceColor.BLACK),
        Piece(PieceType.BISHOP, PieceColor.BLACK),
        Piece(PieceType.KNIGHT, PieceColor.BLACK),
        Piece(PieceType.PAWN, PieceColor.BLACK),
    )

    private val promotionBoard: Board =
        Board.fromFen("4k3/4P3/8/8/8/8/8/4K3 w - - 0 1")
            .movePiece(square("e7"), square("e8"))
            .copy(capturedByWhite = allNonKingBlack, capturedByBlack = allNonKingWhite)

    private val fullCapturedCheckBoard: Board =
        Board.fromFen("4k3/8/8/8/4R3/8/8/4K3 b - - 0 1")
            .copy(capturedByWhite = allNonKingBlack, capturedByBlack = allNonKingWhite)

    private val whiteMateBoard: Board = listOf(
        "e2" to "e4", "e7" to "e5",
        "f1" to "c4", "b8" to "c6",
        "d1" to "h5", "g8" to "f6",
        "h5" to "f7",
    ).fold(Board.initialState) { b, (from, to) -> b.movePiece(square(from), square(to)) }

    private val blackMateBoard: Board = listOf(
        "f2" to "f3", "e7" to "e5",
        "g2" to "g4", "d8" to "h4",
    ).fold(Board.initialState) { b, (from, to) -> b.movePiece(square(from), square(to)) }

    private val stalemateBoard: Board =
        Board.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1")

    private val insufficientMaterialBoard: Board =
        Board.fromFen("4k3/8/8/8/8/8/8/4K3 w - - 0 1")
}
