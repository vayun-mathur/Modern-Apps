package com.vayunmathur.games.chess.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The mandatory draw rules the local game must end on by itself: fivefold
 * repetition and the seventy-five-move rule. Their claim-only forms (threefold,
 * fifty-move) must NOT end the game, so the third repetition and the 50-move
 * (100-ply) mark are asserted to keep playing.
 */
class ChessDrawRulesTest {
    private fun sq(file: Char, rank: Int) = Position(8 - rank, file - 'a')

    /** One knight-shuffle cycle: returns to the initial position in four plies. */
    private fun shuffleCycle(board: Board): Board {
        var b = board
        b = b.movePiece(sq('g', 1), sq('f', 3)) // Nf3
        b = b.movePiece(sq('g', 8), sq('f', 6)) // Nf6
        b = b.movePiece(sq('f', 3), sq('g', 1)) // Ng1
        b = b.movePiece(sq('f', 6), sq('g', 8)) // Ng8
        return b
    }

    @Test
    fun `fivefold repetition is a draw but the third occurrence is not`() {
        // FEN: rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -
        // Sequence: (Nf3 Nf6 Ng1 Ng8) repeated. The start position occurs at
        // plies 0, 4, 8, 12, 16 — the fifth occurrence must end the game.
        var board = Board.initialState
        repeat(2) { board = shuffleCycle(board) }
        assertFalse(
            board.isFivefoldRepetition(PieceColor.WHITE),
            "third occurrence (8 plies) is claim-only, not an automatic draw",
        )
        repeat(2) { board = shuffleCycle(board) }
        assertTrue(
            board.isFivefoldRepetition(PieceColor.WHITE),
            "fifth occurrence (16 plies) is an automatic draw",
        )
    }

    @Test
    fun `repetition needs the same side to move`() {
        var board = Board.initialState
        repeat(4) { board = shuffleCycle(board) }
        assertFalse(board.isFivefoldRepetition(PieceColor.BLACK))
    }

    @Test
    fun `seventy five moves without pawn move or capture is a draw`() {
        val quiet = Move(
            sq('g', 1), sq('f', 3),
            Piece(PieceType.KNIGHT, PieceColor.WHITE),
        )
        fun boardWith(moves: List<Move>) = Board(Board.initialState.pieces, moves = moves)

        assertFalse(boardWith(List(100) { quiet }).isSeventyFiveMoveDraw(), "50 moves: claim only")
        assertFalse(boardWith(List(149) { quiet }).isSeventyFiveMoveDraw())
        assertTrue(boardWith(List(150) { quiet }).isSeventyFiveMoveDraw())

        val pawnMove = Move(
            sq('e', 2), sq('e', 4),
            Piece(PieceType.PAWN, PieceColor.WHITE),
        )
        assertFalse(
            boardWith(List(150) { quiet } + pawnMove).isSeventyFiveMoveDraw(),
            "a pawn move resets the count",
        )
        val capture = quiet.copy(capturedPiece = Piece(PieceType.PAWN, PieceColor.BLACK))
        assertFalse(
            boardWith(listOf(capture) + List(149) { quiet }).isSeventyFiveMoveDraw(),
            "a capture resets the count",
        )
    }
}
