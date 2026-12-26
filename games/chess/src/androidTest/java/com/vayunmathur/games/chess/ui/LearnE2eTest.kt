package com.vayunmathur.games.chess.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E tests for Learn / Lessons (`Route.Learn` + `Route.LearnStage`):
 * - Opening a stage shows `StageIntroDialog` ("Stage N: title" + "Let's go!")
 * - Completing a level shows "Well done!" + "Next", advances to the next level, updates
 *   `LevelStepper` stars, allows jumping between levels, and persists progress on Learn Home
 * - Failing a Learn level shows "Not quite — try again." + "Retry", Retry resets the board,
 *   and solving the final level opens `StageCompleteDialog` ("Stage N complete", "Next: ...",
 *   "Back to menu") and transitions to the next stage
 */
@RunWith(AndroidJUnit4::class)
class LearnE2eTest {
    @Test
    fun rookStage_introSolveNextLevel_stepperAndProgressPersistence() {
        val session = ChessE2eHarness.launch()

        session.tapText(ChessTestSession.LEARN_TAB_LABEL)
        session.waitText("Chess pieces")
        session.waitText("The rook")
        session.waitText("0/6")

        // Open Stage 1: The rook -> dismiss StageIntroDialog.
        session.tapText("The rook")
        session.waitText("Stage 1: The rook")
        session.tapText("Let's go!")
        session.waitGone(By.text("Stage 1: The rook"))

        // Level 1: move the rook from e2 to the star on e7 (modeled as a Black Pawn target).
        session.waitText("Move the rook to the star!")
        session.move("e2, White Rook", "e7, Black Pawn")
        session.waitText("Well done!")
        session.tapText("Next")

        // Level 2 loads and LevelStepper marks Level 1 as completed with 3 stars.
        session.waitText("Grab all the stars!")
        session.waitDesc("c7, White Rook")
        session.waitDesc("c5, Black Pawn")
        session.waitDesc("g5, Black Pawn")
        session.waitDesc("Level 1, 3 stars")

        // Jump directly to Level 3 via LevelStepper.
        session.tapDesc("Level 3")
        session.waitDesc("d4, White Rook")
        session.waitDesc("a4, Black Pawn")

        // Navigate back to Learn Home and verify 1/6 progress persisted.
        session.device.pressBack()
        session.waitText("The rook")
        session.waitText("1/6")
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun checkInOneStage_wrongMoveRetry_correctSolve_andStageCompleteToNextStage() {
        val session = ChessE2eHarness.launch()

        session.tapText(ChessTestSession.LEARN_TAB_LABEL)
        session.waitText("Chess pieces")
        session.scrollUntilText("Check in one").click()

        session.waitText("Stage 10: Check in one")
        session.tapText("Let's go!")
        session.waitGone(By.text("Stage 10: Check in one"))

        // Level 1 wrong move: a1 -> a2 fails to give check -> Failed state with Retry button.
        session.waitDesc("a1, White Rook")
        session.waitDesc("e8, Black King")
        session.move("a1, White Rook", "a2, empty")
        session.waitText("Not quite — try again.")
        session.waitText("Retry")

        // Tap Retry: resets board back to a1 and clears failure text.
        session.tapText("Retry")
        session.waitGone(By.text("Not quite — try again."))
        session.waitDesc("a1, White Rook")
        session.waitDesc("a2, empty")

        // Correct move: a1 -> e1 gives check safely (a8 hangs to the Black Bishop on c6).
        session.move("a1, White Rook", "e1, empty")
        session.waitText("Well done!")
        session.waitText("Next")

        // Jump to final level (Level 7): discovered check e4 -> c5 triggers StageCompleteDialog.
        session.tapDesc("Level 7")
        session.waitDesc("e4, White Knight")
        session.waitDesc("e1, White Queen")
        session.waitDesc("e7, Black King")
        session.move("e4, White Knight", "c5, empty")

        session.waitText("Stage 10 complete")
        session.waitTextContains("Your score: ")
        session.waitText("Back to menu")
        session.tapText("Next: Out of check")

        // Advances straight to Stage 11 intro dialog; dismiss and return to Learn Home.
        session.waitText("Stage 11: Out of check")
        session.tapText("Let's go!")
        session.waitGone(By.text("Stage 11: Out of check"))
        session.waitDesc("e1, White King")
        session.device.pressBack()
        session.waitText("Check in one")
        assertEquals(session.packageName, session.device.currentPackageName)
    }
}
