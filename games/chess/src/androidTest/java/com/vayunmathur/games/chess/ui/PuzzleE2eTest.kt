package com.vayunmathur.games.chess.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.games.chess.util.PuzzleDifficulty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E tests for Puzzles (`Route.Puzzles`):
 * - Deterministic puzzle fixture: wrong move enters Failed ("Not quite — try again.") with
 *   "Show Solution" and NO "Retry" button, board stays at pre-move position, and direct retry by
 *   moving the correct piece solves the puzzle
 * - Wrong move followed by "Show Solution" replays the solution to "Solved!" with NO "Retry" button
 * - Multi-move puzzle with automatic opponent reply
 * - Promotion puzzle: Cancel restores pawn; wrong promotion enters Failed & restores pawn (NO Retry
 *   button); direct retry with right promotion solves
 * - Offline difficulty switching (Easy / Medium / Hard) and Next Puzzle over bundled `puzzles.dat`
 */
@RunWith(AndroidJUnit4::class)
class PuzzleE2eTest {
    @Test
    fun wrongMove_showsFailedAndShowSolution_noRetryButton_directMoveRetrySolves() {
        val session =
            ChessE2eHarness.launch { ctx ->
                ChessE2eHarness.seedPuzzle(
                    context = ctx,
                    startFen = MATE_IN_ONE_FEN,
                    solutionUcis = listOf("a7a6", "e2e8"),
                    solutionIndex = 1,
                    rating = 1050,
                    difficulty = PuzzleDifficulty.EASY,
                )
            }

        session.tapText(ChessTestSession.PUZZLES_TAB_LABEL)
        session.waitText("Rating 1050")
        session.waitText("White to move.")
        session.waitText("Your turn — find the best move.")
        session.waitDesc("e2, White Rook")
        session.waitDesc("e3, empty")
        session.waitDesc("e8, empty")
        assertNull("Show Solution must be hidden while solving", session.device.findObject(By.text("Show Solution")))
        assertNull("Retry button must never appear in Puzzles", session.device.findObject(By.text("Retry")))

        // Legal-but-wrong move: e2 -> e3.
        session.move("e2, White Rook", "e3, empty")
        session.waitText("Not quite — try again.")
        session.waitText("Show Solution")
        assertNull(
            "Puzzles failed state must NOT show a Retry button",
            session.device.findObject(By.text("Retry")),
        )
        // Board remains at the pre-wrong-move position for direct retry.
        session.waitDesc("e2, White Rook")
        session.waitDesc("e3, empty")

        // Direct retry by moving: e2 -> e8 solves immediately without any Retry button.
        session.move("e2, White Rook", "e8, empty")
        session.waitText("Solved!")
        session.waitDesc("e8, White Rook")
        session.waitDesc("e2, empty")
        session.waitGone(By.text("Show Solution"))
        assertNull("Retry button must never appear in Puzzles", session.device.findObject(By.text("Retry")))
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun wrongMove_showSolution_replaysMovesToSolved_noRetryButton() {
        val session =
            ChessE2eHarness.launch { ctx ->
                ChessE2eHarness.seedPuzzle(
                    context = ctx,
                    startFen = MATE_IN_ONE_FEN,
                    solutionUcis = listOf("a7a6", "e2e8"),
                    solutionIndex = 1,
                    rating = 1120,
                    difficulty = PuzzleDifficulty.EASY,
                )
            }

        session.tapText(ChessTestSession.PUZZLES_TAB_LABEL)
        session.waitText("Rating 1120")
        session.waitText("Your turn — find the best move.")

        // Trigger Failed state, assert no Retry button, then tap Show Solution.
        session.move("e2, White Rook", "e3, empty")
        session.waitText("Not quite — try again.")
        assertNull(
            "Puzzles failed state must NOT show a Retry button",
            session.device.findObject(By.text("Retry")),
        )
        session.tapText("Show Solution")

        // Replay plays a7a6 then e2e8 and finishes on Solved!.
        session.waitText("Solved!")
        session.waitDesc("a6, Black Pawn")
        session.waitDesc("e8, White Rook")
        session.waitDesc("e2, empty")
        assertNull("Retry button must never appear in Puzzles", session.device.findObject(By.text("Retry")))
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun multiMovePuzzle_opponentAutoReplies_thenSecondMoveSolves() {
        val session =
            ChessE2eHarness.launch { ctx ->
                ChessE2eHarness.seedPuzzle(
                    context = ctx,
                    startFen = MULTI_MOVE_FEN,
                    solutionUcis = listOf("h7h6", "e2e8", "g8h7", "e1e7"),
                    solutionIndex = 1,
                    rating = 1450,
                    difficulty = PuzzleDifficulty.MEDIUM,
                )
            }

        session.tapText(ChessTestSession.PUZZLES_TAB_LABEL)
        session.waitText("Rating 1450")
        session.waitText("Your turn — find the best move.")
        session.waitDesc("e2, White Rook")
        session.waitDesc("g8, Black King")

        // First player move: e2 -> e8; opponent auto-replies g8 -> h7.
        session.move("e2, White Rook", "e8, empty")
        session.waitDesc("e8, White Rook")
        session.waitDesc("h7, Black King")
        session.waitDesc("g8, empty")
        session.waitText("Your turn — find the best move.")

        // Second player move: e1 -> e7 completes the puzzle.
        session.move("e1, White Rook", "e7, empty")
        session.waitDesc("e7, White Rook")
        session.waitText("Solved!")
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun promotionPuzzle_cancelAndWrongPromotion_restorePawnForDirectRetry() {
        val session =
            ChessE2eHarness.launch { ctx ->
                ChessE2eHarness.seedPuzzle(
                    context = ctx,
                    startFen = PROMOTION_FEN,
                    solutionUcis = listOf("h7h6", "b7b8q"),
                    solutionIndex = 1,
                    rating = 1300,
                    difficulty = PuzzleDifficulty.MEDIUM,
                )
            }

        session.tapText(ChessTestSession.PUZZLES_TAB_LABEL)
        session.waitText("Rating 1300")
        session.waitText("Your turn — find the best move.")

        // Cancel promotion dialog: pawn returns to b7 and puzzle stays Solving.
        session.move("b7, White Pawn", "b8, empty")
        session.waitText("Promote Pawn")
        session.clickDialogButton("Promote Pawn", "Cancel")
        session.waitGone(By.text("Promote Pawn"))
        session.waitDesc("b7, White Pawn")
        session.waitDesc("b8, empty")
        session.waitText("Your turn — find the best move.")

        // Wrong promotion piece: restores pawn to b7, enters Failed with Show Solution & NO Retry.
        session.move("b7, White Pawn", "b8, empty")
        session.waitText("Promote Pawn")
        session.tapDesc("White Knight")
        session.waitGone(By.text("Promote Pawn"))
        session.waitText("Not quite — try again.")
        session.waitText("Show Solution")
        assertNull("Puzzles failed state must NOT show a Retry button", session.device.findObject(By.text("Retry")))
        session.waitDesc("b7, White Pawn")
        session.waitDesc("b8, empty")

        // Direct retry by moving again and selecting the right promotion (Queen).
        session.move("b7, White Pawn", "b8, empty")
        session.waitText("Promote Pawn")
        session.tapDesc("White Queen")
        session.waitGone(By.text("Promote Pawn"))
        session.waitDesc("b8, White Queen")
        session.waitText("Solved!")
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun difficultySwitcher_andNextPuzzle_loadsRatingBandsOffline() {
        val session = ChessE2eHarness.launch()
        session.tapText(ChessTestSession.PUZZLES_TAB_LABEL)
        session.waitText("Your turn — find the best move.")

        session.tapText("Medium")
        assertTrue(
            "Medium puzzle rating did not settle in 1200..1799",
            session.waitUntil {
                session.device.findObject(By.text("Your turn — find the best move.")) != null &&
                    currentRating(session) in 1200..1799
            },
        )

        session.tapText("Hard")
        assertTrue(
            "Hard puzzle rating did not settle in 1800..2799",
            session.waitUntil {
                session.device.findObject(By.text("Your turn — find the best move.")) != null &&
                    currentRating(session) in 1800..2799
            },
        )

        session.tapText("Easy")
        assertTrue(
            "Easy puzzle rating did not settle in 400..1199",
            session.waitUntil {
                session.device.findObject(By.text("Your turn — find the best move.")) != null &&
                    currentRating(session) in 400..1199
            },
        )

        session.tapText("Next Puzzle")
        session.waitText("Your turn — find the best move.")
        assertTrue("Next Puzzle rating missing", currentRating(session) in 400..1199)
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    private fun currentRating(session: ChessTestSession): Int {
        val text = session.device.findObject(By.textContains("Rating "))?.text ?: return -1
        return text.removePrefix("Rating ").trim().toIntOrNull() ?: -1
    }

    private companion object {
        private const val MATE_IN_ONE_FEN = "6k1/p4ppp/8/8/8/8/4R3/6K1 b - - 0 1"
        private const val MULTI_MOVE_FEN = "6k1/5ppp/8/8/8/8/4R3/4R1K1 b - - 0 1"
        private const val PROMOTION_FEN = "7k/1P4pp/8/8/8/8/8/6K1 b - - 0 1"
    }
}
