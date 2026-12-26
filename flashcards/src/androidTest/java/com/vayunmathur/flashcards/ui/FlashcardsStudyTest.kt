package com.vayunmathur.flashcards.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.flashcards.data.CardState
import com.vayunmathur.flashcards.data.getCardsByDeckImpl
import com.vayunmathur.flashcards.data.getReviewLogsByDeckOrderedImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Study & review session journeys:
 * - End-to-end deck -> add card -> Study -> Show answer -> grade Good -> completion state
 * - Direct Play entry from deck list, tap-to-flip, all four grade buttons
 *   (Again, Hard, Good, Easy), in-session re-queueing, Undo, Suspend, and completion state.
 */
@RunWith(AndroidJUnit4::class)
class FlashcardsStudyTest {
    private val harness = FlashcardsTestHarness()

    @Test
    fun createDeck_addCard_study_flipAndGrade() {
        harness.resetAppState()
        harness.launchApp()

        // Create deck through FAB dialog.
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

        // Empty deck marker, then add a card.
        harness.waitText("No cards yet")
        harness.waitText("Tap + to add or import cards")
        harness.waitClickableDesc("Add").click()
        harness.waitText("New card")
        val cardFields =
            harness.device.wait(
                Until.findObjects(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("card fields never appeared", cardFields)
        assertTrue("card editor has no front and back fields", cardFields!!.size > 1)
        cardFields[0].click()
        cardFields[0].setText(FRONT_TEXT)
        cardFields[1].click()
        cardFields[1].setText(BACK_TEXT)
        harness.waitDesc("Save").click()
        harness.waitText(FRONT_TEXT)

        // Fresh card is due, so Study is offered; reveal answer and verify all 4 grade buttons.
        harness.waitText("Study").click()
        harness.waitText(FRONT_TEXT)
        harness.waitText("Show answer").click()
        harness.waitTextContains(BACK_TEXT)
        harness.waitText("Again")
        harness.waitText("Hard")
        harness.waitText("Good")
        harness.waitText("Easy")

        // Grade Good -> session finishes in completion state.
        harness.waitText("Good").click()
        harness.waitText("All caught up!")
        harness.waitText("You have finished this session")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun seededStudy_allFourGrades_tapToFlip_undoSuspendAndCompletion() {
        harness.resetAppState()
        val deckId = harness.seedDeck(REVIEW_DECK_NAME)
        val (_, card1Id) =
            harness.seedBasicCard(
                deckId = deckId,
                front = "Capital of France",
                back = "Paris",
                guid = "0000000000000201",
                position = 1.0,
            )
        val (_, card2Id) =
            harness.seedBasicCard(
                deckId = deckId,
                front = "Capital of Japan",
                back = "Tokyo",
                guid = "0000000000000202",
                position = 2.0,
            )
        val (_, card3Id) =
            harness.seedBasicCard(
                deckId = deckId,
                front = "Capital of Peru",
                back = "Lima",
                guid = "0000000000000203",
                position = 3.0,
            )
        harness.launchApp()

        // Launch review directly from the deck row's Play button.
        harness.waitText(REVIEW_DECK_NAME)
        harness.waitDesc("Play").click()

        // Card 1: tap card face itself to reveal answer, then grade Again (re-queues in session).
        harness.waitText("Capital of France").click()
        harness.waitTextContains("Paris")
        harness.waitText("Again").click()

        // Advances to Card 2; tap Undo to revert the Again grade and bring Card 1 back.
        harness.waitText("Capital of Japan")
        harness.waitDesc("Undo").click()
        harness.waitText("Capital of France")

        // Card 1: reveal via Show answer and grade Hard (new card Hard -> learning, re-queues).
        harness.waitText("Show answer").click()
        harness.waitTextContains("Paris")
        harness.waitText("Hard").click()

        // Card 2: reveal and grade Easy (graduates to REVIEW immediately).
        harness.waitText("Capital of Japan")
        harness.waitText("Show answer").click()
        harness.waitTextContains("Tokyo")
        harness.waitText("Easy").click()

        // Card 3: suspend mid-session via Hide icon (removed from queue and marked suspended).
        harness.waitText("Capital of Peru")
        harness.waitDesc("Hide").click()

        // Card 1 resurfaces from Hard learning step: reveal and grade Good to graduate & finish.
        harness.waitText("Capital of France")
        harness.waitText("Show answer").click()
        harness.waitTextContains("Paris")
        harness.waitText("Good").click()

        // Completion state.
        harness.waitText("All caught up!")
        harness.waitText("You have finished this session")

        // Verify persisted card states and review logs in the repository.
        assertTrue(
            "expected Card 1 & 2 graduated to REVIEW and Card 3 suspended",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                val cards =
                    harness
                        .sync { harness.repository.getCardsByDeckImpl(deckId) }
                        .associateBy { it.id }
                cards[card1Id]?.state == CardState.REVIEW &&
                    cards[card2Id]?.state == CardState.REVIEW &&
                    cards[card3Id]?.isSuspended == true
            },
        )
        val logs = harness.sync { harness.repository.getReviewLogsByDeckOrderedImpl(deckId) }
        // Card 1: Hard + Good (Again was undone); Card 2: Easy; Card 3: suspended (no log).
        assertEquals("expected 3 persisted review logs after undo + suspend", 3, logs.size)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val DECK_NAME = "Journey Study Alpha"
        private const val FRONT_TEXT = "Journey Front Alpha"
        private const val BACK_TEXT = "Journey Back Alpha"
        private const val REVIEW_DECK_NAME = "World Capitals"
    }
}
