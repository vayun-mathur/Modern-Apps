package com.vayunmathur.games.chess.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E smoke test: launches the app cleanly, verifies all four bottom-bar
 * tabs render without any permission gate, and exercises tab switching across
 * every top-level destination.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    @Test
    fun launch_grantsPermissions_showsAllFourTabsAndSwitchesCleanly() {
        val session = ChessE2eHarness.launch()

        // All four top-level bottom-bar tabs are visible on launch.
        session.waitText(ChessTestSession.OFFLINE_TAB_LABEL)
        session.waitText(ChessTestSession.ONLINE_TAB_LABEL)
        session.waitText(ChessTestSession.PUZZLES_TAB_LABEL)
        session.waitText(ChessTestSession.LEARN_TAB_LABEL)

        // Round-trip across every tab and return to Offline Play.
        session.tapText(ChessTestSession.ONLINE_TAB_LABEL)
        session.waitText("Sign in with Lichess")

        session.tapText(ChessTestSession.PUZZLES_TAB_LABEL)
        session.waitText("Next Puzzle")

        session.tapText(ChessTestSession.LEARN_TAB_LABEL)
        session.waitText("Chess pieces")

        session.tapText(ChessTestSession.OFFLINE_TAB_LABEL)
        session.waitText(ChessTestSession.NEW_GAME_BUTTON)
        assertEquals(session.packageName, session.device.currentPackageName)
    }
}
