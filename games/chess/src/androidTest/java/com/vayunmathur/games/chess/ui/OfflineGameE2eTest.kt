package com.vayunmathur.games.chess.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.chess.data.PieceColor
import com.vayunmathur.games.chess.util.Difficulty
import com.vayunmathur.games.chess.util.GameMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E tests for Offline Play (`Route.Game` + `Route.GameCenter`):
 * - New Game dialog Cancel vs Confirm (2-Player Local)
 * - Play vs AI dialog (Cancel, Color/Difficulty pickers, Start Game) or graceful hide when
 *   Vulkan fp16 / native inference is unavailable on a headless emulator
 * - Captures (`can capture` hint, `MovesList` SAN, `CapturedPiecesRow`)
 * - Check, Checkmate (Fool's Mate), post-game board input lock, and Achievements screen
 * - Castling (`O-O`)
 * - In-progress game persistence restore + Pawn Promotion dialog Cancel (undo) & Confirm
 */
@RunWith(AndroidJUnit4::class)
class OfflineGameE2eTest {
    @Test
    fun newGameDialog_cancelPreservesBoard_confirmResetsBoard() {
        val session = ChessE2eHarness.launch()
        session.startLocalTwoPlayerGame()

        // Make a move so we can prove Cancel preserves it and Confirm resets it.
        session.move("e2, White Pawn", "e4, empty")
        session.waitDesc("e4, White Pawn")
        session.waitText("e4")

        // Open New Game dialog and press Cancel: the in-progress board must remain untouched.
        session.tapText(ChessTestSession.NEW_GAME_BUTTON)
        session.waitText(ChessTestSession.TWO_PLAYER_LABEL)
        session.clickDialogButton(ChessTestSession.TWO_PLAYER_LABEL, "Cancel")
        session.waitGone(By.text(ChessTestSession.TWO_PLAYER_LABEL))
        session.waitDesc("e4, White Pawn")
        session.waitDesc("e2, empty")

        // Open New Game dialog and confirm 2-Player Local: board and move list reset.
        session.tapText(ChessTestSession.NEW_GAME_BUTTON)
        session.tapText(ChessTestSession.TWO_PLAYER_LABEL)
        session.waitDesc("e2, White Pawn")
        session.waitDesc("e4, empty")
        session.waitGone(By.text("e4"))
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun playVsAi_settingsDialogCancelAndConfirm_orGracefullyHiddenWhenUnavailable() {
        val session = ChessE2eHarness.launch()
        session.tapText(ChessTestSession.NEW_GAME_BUTTON)
        session.waitText(ChessTestSession.TWO_PLAYER_LABEL)

        val humanVsAi = session.device.wait(Until.findObject(By.text("Human vs AI")), AI_PROBE_TIMEOUT_MS)
        if (humanVsAi != null) {
            // Exercise AiSettingsDialog controls and Cancel back to choice dialog.
            humanVsAi.click()
            session.waitText("Start New Game")
            session.waitText("Play as")
            session.waitText("White")
            session.waitText("Black")
            session.waitText("Easy")
            session.waitText("Medium")
            session.waitText("Hard")
            session.waitText("Master")
            session.tapText("Black")
            session.tapText("Hard")
            session.clickDialogButton("Start New Game", "Cancel")
            session.waitText(ChessTestSession.TWO_PLAYER_LABEL)

            // Confirm Play vs AI as White (Easy), play 1. e4, and wait for AI turn to settle.
            session.tapText("Human vs AI")
            session.waitText("Start New Game")
            session.tapText("White")
            session.tapText("Easy")
            session.clickDialogButton("Start New Game", "Start Game")
            session.waitDesc("e2, White Pawn")
            session.move("e2, White Pawn", "e4, empty")
            session.waitDesc("e4, White Pawn")
            session.waitGone(By.text("Thinking…"))

            // Confirm Play vs AI as Black (Easy): board flips and stays responsive.
            session.tapText(ChessTestSession.NEW_GAME_BUTTON)
            session.tapText("Human vs AI")
            session.waitText("Start New Game")
            session.tapText("Black")
            session.tapText("Easy")
            session.clickDialogButton("Start New Game", "Start Game")
            session.waitDesc("e7, Black Pawn")
            session.waitGone(By.text("Thinking…"))
            assertEquals(session.packageName, session.device.currentPackageName)
        } else {
            // Headless emulator without Vulkan fp16 / matching native ABI hides Human vs AI.
            assertNull(session.device.findObject(By.text("Human vs AI")))
            session.clickDialogButton(ChessTestSession.TWO_PLAYER_LABEL, "Cancel")

            // Restoring a saved VsAI game still renders and handles a move cleanly without crashing.
            val aiSession =
                ChessE2eHarness.launch { ctx ->
                    ChessE2eHarness.seedLocalGame(
                        context = ctx,
                        uciMoves = listOf("e2e4", "e7e5"),
                        gameMode = GameMode.VsAI(PieceColor.WHITE, Difficulty.BEGINNER),
                    )
                }
            aiSession.waitDesc("e4, White Pawn")
            aiSession.waitDesc("e5, Black Pawn")
            aiSession.move("g1, White Knight", "f3, empty")
            aiSession.waitDesc("f3, White Knight")
            aiSession.waitGone(By.text("Thinking…"))
            assertEquals(aiSession.packageName, aiSession.device.currentPackageName)
        }
    }

    @Test
    fun twoPlayer_capture_updatesBoardMovesListAndCapturedRow() {
        val session = ChessE2eHarness.launch()
        session.startLocalTwoPlayerGame()

        // Scandinavian capture: 1. e4 d5 2. exd5
        session.move("e2, White Pawn", "e4, empty")
        session.waitDesc("e4, White Pawn")
        session.move("d7, Black Pawn", "d5, empty")
        session.waitDesc("d5, Black Pawn")

        // Selecting e4 marks d5 as capturable before making the capture.
        session.tapDesc("e4, White Pawn")
        assertTrue(
            "d5 Black Pawn was not marked 'can capture'",
            session.waitUntil { session.stateOf("d5, Black Pawn")?.contains("can capture") == true },
        )
        session.tapDesc("d5, Black Pawn")

        session.waitDesc("d5, White Pawn")
        session.waitDesc("e4, empty")
        session.waitText("exd5")
        // CapturedPiecesRow renders captured pieces with standalone piece descriptions.
        session.waitDesc("Black Pawn")
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun twoPlayer_checkCheckmate_locksBoard_andOpensAchievements() {
        val session = ChessE2eHarness.launch()
        session.startLocalTwoPlayerGame()

        // Check without mate: 1. e4 f6 2. Qh5+ then 2... g6 clears Check!.
        session.move("e2, White Pawn", "e4, empty")
        session.move("f7, Black Pawn", "f6, empty")
        session.move("d1, White Queen", "h5, empty")
        session.waitText("Check!")
        assertTrue(
            "e8 Black King was not marked 'in check'",
            session.waitUntil { session.stateOf("e8, Black King")?.contains("in check") == true },
        )
        session.move("g7, Black Pawn", "g6, empty")
        session.waitGone(By.text("Check!"))

        // Fool's Mate: 1. f3 e5 2. g4 Qh4#
        session.startLocalTwoPlayerGame()
        session.move("f2, White Pawn", "f3, empty")
        session.move("e7, Black Pawn", "e5, empty")
        session.move("g2, White Pawn", "g4, empty")
        session.move("d8, Black Queen", "h4, empty")

        session.waitText("Checkmate! Black wins.")
        session.waitText("Qh4#")
        assertTrue(
            "e1 White King was not marked 'in check' on checkmate",
            session.waitUntil { session.stateOf("e1, White King")?.contains("in check") == true },
        )

        // Game over locks board input: tapping a White pawn must not select it.
        session.tapDesc("e2, White Pawn")
        assertFalse("Board accepted piece selection after checkmate", session.isSelected("e2, White Pawn"))

        // Achievements trophy button opens Game Center and back returns to the board.
        session.tapDesc("Achievements")
        session.waitText("Game Center")
        session.waitText("First Mate")
        session.waitText("Blitzkrieg")
        session.device.pressBack()
        session.waitText(ChessTestSession.NEW_GAME_BUTTON)
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun twoPlayer_castling_movesKingAndRook_logsOO() {
        val session = ChessE2eHarness.launch()
        session.startLocalTwoPlayerGame()

        // 1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. O-O
        session.move("e2, White Pawn", "e4, empty")
        session.move("e7, Black Pawn", "e5, empty")
        session.move("g1, White Knight", "f3, empty")
        session.move("b8, Black Knight", "c6, empty")
        session.move("f1, White Bishop", "c4, empty")
        session.move("g8, Black Knight", "f6, empty")
        session.move("e1, White King", "g1, empty")

        session.waitDesc("g1, White King")
        session.waitDesc("f1, White Rook")
        session.waitDesc("e1, empty")
        session.waitDesc("h1, empty")
        session.waitText("O-O")
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun restoredGame_pawnPromotionDialog_cancelRestoresPawn_confirmPromotesToQueen() {
        val session =
            ChessE2eHarness.launch { ctx ->
                ChessE2eHarness.seedLocalGame(
                    context = ctx,
                    uciMoves = listOf("a2a4", "b7b5", "a4b5", "a7a6", "b5a6", "b8c6", "a6a7", "a8b8"),
                )
            }

        // Restored position has White Pawn on a7 ready to capture Black Rook on b8.
        session.waitDesc("a7, White Pawn")
        session.waitDesc("b8, Black Rook")
        session.waitText("4.")

        // Step onto promotion square -> Cancel must undo the step and restore both pieces.
        session.move("a7, White Pawn", "b8, Black Rook")
        session.waitText("Promote Pawn")
        assertNotNull(session.waitDesc("White Queen"))
        assertNotNull(session.waitDesc("White Rook"))
        assertNotNull(session.waitDesc("White Bishop"))
        assertNotNull(session.waitDesc("White Knight"))
        session.clickDialogButton("Promote Pawn", "Cancel")
        session.waitGone(By.text("Promote Pawn"))
        session.waitDesc("a7, White Pawn")
        session.waitDesc("b8, Black Rook")

        // Step onto promotion square again -> Confirm White Queen completes promotion.
        session.move("a7, White Pawn", "b8, Black Rook")
        session.waitText("Promote Pawn")
        session.tapDesc("White Queen")
        session.waitGone(By.text("Promote Pawn"))
        session.waitDesc("b8, White Queen")
        session.waitDesc("a7, empty")
        session.waitText("axb8=Q")
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    private companion object {
        private const val AI_PROBE_TIMEOUT_MS = 3_000L
    }
}
