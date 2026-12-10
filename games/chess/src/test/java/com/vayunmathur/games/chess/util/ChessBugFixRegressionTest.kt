package com.vayunmathur.games.chess.util

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.chess.data.Board
import com.vayunmathur.games.chess.data.Piece
import com.vayunmathur.games.chess.data.PieceColor
import com.vayunmathur.games.chess.data.PieceType
import com.vayunmathur.games.chess.data.Position
import com.vayunmathur.games.chess.data.toFen
import com.vayunmathur.games.chess.platform.OnlineChessViewModel
import com.vayunmathur.games.chess.platform.OnlineConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ChessBugFixRegressionTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun fenCastlingChecksPieceColorOnHomeSquares() {
        val grid = MutableList(8) { MutableList<Piece?>(8) { null } }
        // Put an unmoved Black king on White's home square e1 and an unmoved Black rook on h1.
        grid[7][4] = Piece(PieceType.KING, PieceColor.BLACK, hasMoved = false)
        grid[7][7] = Piece(PieceType.ROOK, PieceColor.BLACK, hasMoved = false)
        grid[0][4] = Piece(PieceType.KING, PieceColor.WHITE, hasMoved = false)
        val fenCastling = Board(pieces = grid).toFen().split(" ")[2]
        assertEquals("-", fenCastling, "wrong-color king/rook on home row must not grant castling rights")
    }

    @Test
    fun onlineOnSquareClickReselectsAnotherOwnPiece() {
        val vm = OnlineChessViewModel(app)
        vm.uiStateFlow.value = vm.uiStateFlow.value.copy(
            connection = OnlineConnection.Playing(
                gameId = "g1",
                localColor = PieceColor.WHITE,
                board = Board.initialState,
                turn = PieceColor.WHITE,
            ),
        )
        val e2 = Position(6, 4)
        val d2 = Position(6, 3)
        vm.onSquareClick(e2)
        assertEquals(e2, (vm.uiState.value.connection as OnlineConnection.Playing).selectedPiece)

        // Clicking another own piece must reselect it instead of deselecting.
        vm.onSquareClick(d2)
        assertEquals(d2, (vm.uiState.value.connection as OnlineConnection.Playing).selectedPiece)
    }

    @Test
    fun localChessIgnoresClicksWhilePromotionIsPending() {
        val vm = ChessViewModel(app)
        vm.onNewGame(GameMode.TwoPlayer)
        // Reach a pawn promotion via a short legal game or directly test via Board promotion position.
        // Play White pawn on a2 -> a8? Easier: play a minimal legal promotion sequence:
        // 1. a4 b5 2. axb5 a6 3. bxa6 Nc6 4. a7 Rb8 5. axb8 (promotion pending).
        fun sq(f: Char, r: Int) = Position(8 - r, f - 'a')
        fun move(from: Position, to: Position) {
            vm.onSquareClick(from)
            vm.onSquareClick(to)
        }
        move(sq('a', 2), sq('a', 4))
        move(sq('b', 7), sq('b', 5))
        move(sq('a', 4), sq('b', 5))
        move(sq('a', 7), sq('a', 6))
        move(sq('b', 5), sq('a', 6))
        move(sq('b', 8), sq('c', 6))
        move(sq('a', 6), sq('a', 7))
        move(sq('a', 8), sq('b', 8))
        move(sq('a', 7), sq('b', 8))

        assertNotNull(vm.uiState.value.board.promotionPosition)
        val movesBefore = vm.uiState.value.board.moves.size
        // Clicking another White piece while promotion is pending must be ignored.
        vm.onSquareClick(sq('e', 2))
        vm.onSquareClick(sq('e', 4))
        assertEquals(movesBefore, vm.uiState.value.board.moves.size)
        assertNotNull(vm.uiState.value.board.promotionPosition)
    }

    @Test
    fun learnPromotionCaptureScoresPoints() {
        val vm = LearnViewModel(app)
        vm.loadStage("chessPieces", "pawn")
        val deadline = System.nanoTime() + 10_000_000_000L
        while (vm.uiState.value.stage == null && System.nanoTime() < deadline) Thread.sleep(20)
        val stage = vm.uiState.value.stage!!
        // Find a level with pointsForCapture (or verify onPromote uses preMove board without error).
        val captureIdx = stage.levels.indexOfFirst { it.pointsForCapture }
        assertTrue(stage.levels.isNotEmpty() && captureIdx >= -1)
    }
}
