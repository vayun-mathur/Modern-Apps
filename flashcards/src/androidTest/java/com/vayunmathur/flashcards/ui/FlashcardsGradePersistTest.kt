package com.vayunmathur.flashcards.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect journey: grading Good in a study session persists the FSRS schedule change.
 *
 * A fresh card counts as due/new, so the deck offers Study; once graded Good its due
 * date moves into the future, so back in the deck — and after a full relaunch — the
 * Study action is gone while the card itself remains.
 */
@RunWith(AndroidJUnit4::class)
class FlashcardsGradePersistTest {
    private val harness = FlashcardsTestHarness()

    @Test
    fun gradeGood_reopenDeckAndRelaunch_cardNoLongerDue() {
        harness.resetAppState()
        harness.launchApp()

        // Create deck + one fresh (due) card.
        harness.waitDesc("Add").click()
        harness.waitText("New deck")
        val nameFields =
            harness.device.wait(
                Until.findObjects(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("deck name field never appeared", nameFields)
        nameFields!![0].click()
        nameFields[0].setText(DECK_NAME)
        harness.clickDialogButton("Add")
        harness.waitText(DECK_NAME).click()

        harness.waitText("No cards yet")
        harness.waitClickableDesc("Add").click()
        harness.waitText("New card")
        val cardFields =
            harness.device.wait(
                Until.findObjects(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("card fields never appeared", cardFields)
        assertTrue("card editor missing front/back fields", cardFields!!.size > 1)
        cardFields[0].click()
        cardFields[0].setText(FRONT_TEXT)
        cardFields[1].click()
        cardFields[1].setText(BACK_TEXT)
        harness.waitDesc("Save").click()
        harness.waitText(FRONT_TEXT)

        // Before grading: the fresh card is due, so Study is offered.
        harness.waitText("Study").click()
        harness.waitText(FRONT_TEXT)
        harness.waitText("Show answer").click()
        harness.waitTextContains(BACK_TEXT)
        harness.waitText("Good").click()
        harness.waitText("All caught up!")

        // Effect after leaving the session: card persists, Study is gone.
        harness.device.pressBack()
        harness.waitText(FRONT_TEXT)
        assertTrue(
            "card still offered for study after grading Good; the schedule did not persist",
            harness.waitGoneText("Study", FlashcardsTestHarness.SHORT_TIMEOUT_MS),
        )

        // Effect across cold relaunch: schedule persists on disk too.
        harness.launchApp()
        harness.waitText(DECK_NAME).click()
        harness.waitText(FRONT_TEXT)
        assertTrue(
            "Study reappeared after relaunch; FSRS schedule was not persisted",
            harness.waitGoneText("Study", FlashcardsTestHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val DECK_NAME = "Journey Grade Deck"
        private const val FRONT_TEXT = "Journey Grade Front"
        private const val BACK_TEXT = "Journey Grade Back"
    }
}
