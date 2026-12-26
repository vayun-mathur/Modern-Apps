package com.vayunmathur.games.chess.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E: verifies the Puzzles and Learn tabs load their initial
 * offline content cleanly.
 *
 * On Puzzles, opening the tab deals a puzzle directly into Solving: the visible
 * chrome is the difficulty pills, rating header, prompt, and Next Puzzle button —
 * Show Solution appears only after a wrong move, and there is never a Retry button.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun puzzlesTab_openPuzzle_showsSolvingChrome_withoutShowSolutionOrRetry() {
        val session = ChessE2eHarness.launch()

        session.tapText(ChessTestSession.PUZZLES_TAB_LABEL)

        session.waitText("Easy")
        session.waitText("Medium")
        session.waitText("Hard")
        session.waitTextContains("Rating ")
        session.waitText("Your turn — find the best move.")
        session.waitText("Next Puzzle")

        assertNull(
            "Show Solution should not appear while puzzle is still in Solving state",
            session.device.findObject(By.text("Show Solution")),
        )
        assertNull(
            "Puzzles must never render a Retry button",
            session.device.findObject(By.text("Retry")),
        )
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun learnTab_showsLearnStageList() {
        val session = ChessE2eHarness.launch()

        session.tapText(ChessTestSession.LEARN_TAB_LABEL)

        session.waitText("Chess pieces")
        session.waitText("The rook")
        session.waitText("The bishop")
        session.scrollUntilText("Fundamentals")
        assertEquals(session.packageName, session.device.currentPackageName)
    }
}
