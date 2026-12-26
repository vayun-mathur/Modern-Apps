package com.vayunmathur.games.chess.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect journey: local 2-player e2 -> e4 moves the pawn off e2 onto e4,
 * marks both squares with the last-move state, and records `1. e4` in the move list.
 */
@RunWith(AndroidJUnit4::class)
class EffectJourneyTest {

    @Test
    fun twoPlayer_e2e4_pawnLeavesE2_landsOnE4_andLogsMove() {
        val session = ChessE2eHarness.launch()
        session.startLocalTwoPlayerGame()

        // Fresh board: e2 pawn is home and e4 is empty.
        session.waitDesc("e2, White Pawn")
        session.waitDesc("e4, empty")

        // Play 1. e4.
        session.move("e2, White Pawn", "e4, empty")

        // Effect on board state, last-move state descriptions, and SAN move list.
        session.waitDesc("e4, White Pawn")
        session.waitDesc("e2, empty")
        assertTrue(
            "e4 did not carry last-move state after 1. e4",
            session.waitUntil { session.stateOf("e4, White Pawn")?.contains("last move") == true },
        )
        assertTrue(
            "e2 did not carry last-move state after 1. e4",
            session.waitUntil { session.stateOf("e2, empty")?.contains("last move") == true },
        )
        session.waitText("1.")
        session.waitText("e4")
        assertEquals(session.packageName, session.device.currentPackageName)
    }
}
