package com.vayunmathur.games.chess.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gameplay journey: launch onto the offline board, start a 2-player local game,
 * select a white pawn to verify selection + legal-move accessibility states,
 * reselect another piece, and deselect on an illegal target.
 */
@RunWith(AndroidJUnit4::class)
class GamePlayTest {

    @Test
    fun launch_newLocalGame_selectReselectDeselectPawn_updatesHints() {
        val session = ChessE2eHarness.launch()
        session.startLocalTwoPlayerGame()

        // Freshly dealt board: White / Black move-list headers plus New Game button.
        session.waitText("White")
        session.waitText("Black")
        session.waitText(ChessTestSession.NEW_GAME_BUTTON)

        // Select e2 pawn: becomes selected and marks e3 & e4 as legal moves.
        session.tapDesc("e2, White Pawn")
        assertTrue(
            "e2 pawn was not marked selected after tapping it",
            session.waitUntil { session.isSelected("e2, White Pawn") },
        )
        assertTrue(
            "e3 was not marked as a legal move after selecting e2",
            session.waitUntil { session.stateOf("e3, empty")?.contains("legal move") == true },
        )
        assertTrue(
            "e4 was not marked as a legal move after selecting e2",
            session.waitUntil { session.stateOf("e4, empty")?.contains("legal move") == true },
        )

        // Tapping another own piece reselects it and moves legal-move hints.
        session.tapDesc("d2, White Pawn")
        assertTrue(
            "d2 pawn was not selected when reselecting another own piece",
            session.waitUntil { session.isSelected("d2, White Pawn") },
        )
        assertTrue(
            "d4 was not marked as a legal move after reselecting d2",
            session.waitUntil { session.stateOf("d4, empty")?.contains("legal move") == true },
        )

        // Tapping an illegal empty square deselects without moving.
        session.tapDesc("a5, empty")
        assertTrue(
            "d2 pawn remained selected after tapping an illegal square",
            session.waitUntil { !session.isSelected("d2, White Pawn") },
        )
        assertFalse(session.isSelected("e2, White Pawn"))
        session.waitText(ChessTestSession.NEW_GAME_BUTTON)
        assertEquals(session.packageName, session.device.currentPackageName)
    }
}
