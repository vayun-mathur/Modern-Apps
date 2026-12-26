package com.vayunmathur.flashcards.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.flashcards.data.getAllDecksImpl
import com.vayunmathur.flashcards.data.getNotesByDeckImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deck CRUD journeys: empty & seeded deck lists, create-deck dialog blank guard,
 * Cancel & Confirm, and delete-deck dialog Cancel, Confirm, and Undo snackbar.
 */
@RunWith(AndroidJUnit4::class)
class FlashcardsDeckTest {
    private val harness = FlashcardsTestHarness()

    @Test
    fun fabCreateDeck_blankGuardCancelAndConfirm_showsDeckInList() {
        harness.resetAppState()
        harness.launchApp()

        harness.waitText("No decks yet")

        // Open New deck dialog: Add is disabled while name is blank.
        harness.waitDesc("Add").click()
        harness.waitText("New deck")
        val disabledAdd =
            harness.waitSelector(
                By.text("Add"),
                FlashcardsTestHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Add confirm button never appeared", disabledAdd)
        assertFalse(
            "Add button should be disabled when deck name is blank",
            harness.isControlEnabled(disabledAdd),
        )

        // Type a name, then tap Cancel: dialog dismisses and no deck is created.
        val cancelFields =
            harness.device.wait(
                Until.findObjects(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("deck name field never appeared", cancelFields)
        cancelFields!![0].click()
        cancelFields[0].setText(CANCELED_DECK_NAME)
        harness.clickDialogButton("Cancel")
        assertTrue("new-deck dialog did not dismiss on Cancel", harness.waitGoneText("New deck"))
        harness.waitText("No decks yet")
        assertTrue(
            "canceled deck must not be persisted",
            harness.sync { harness.repository.getAllDecksImpl() }.none { it.name == CANCELED_DECK_NAME },
        )

        // Re-open New deck dialog, type name, and Confirm.
        harness.waitDesc("Add").click()
        harness.waitText("New deck")
        val confirmFields =
            harness.device.wait(
                Until.findObjects(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("deck name field never appeared on reopen", confirmFields)
        confirmFields!![0].click()
        confirmFields[0].setText(DECK_NAME)
        harness.clickDialogButton("Add")

        harness.waitText(DECK_NAME)
        harness.waitText("0 due · 0 new · 0 cards")
        assertTrue(
            "created deck was not persisted in repository",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness.sync { harness.repository.getAllDecksImpl() }.any { it.name == DECK_NAME }
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun seededDecks_deleteDeckDialog_cancelConfirmAndUndo() {
        harness.resetAppState()
        val bioDeckId = harness.seedDeck(SEEDED_BIO_DECK, position = 0.0)
        harness.seedBasicCard(
            deckId = bioDeckId,
            front = "Cell powerhouse",
            back = "Mitochondria",
            guid = "0000000000000101",
        )
        harness.seedDeck(SEEDED_HISTORY_DECK, position = 1.0)
        harness.launchApp()

        // Seeded deck rows show accurate due/new/total counts.
        val bioRow = harness.waitText(SEEDED_BIO_DECK)
        harness.waitText("0 due · 1 new · 1 card")
        harness.waitText(SEEDED_HISTORY_DECK)
        harness.waitText("0 due · 0 new · 0 cards")

        // Long-press Biology Deck -> Delete dialog -> Cancel keeps the deck intact.
        harness.longPress(bioRow)
        harness.waitText("Delete \"$SEEDED_BIO_DECK\" and all its cards?")
        harness.clickDialogButton("Cancel")
        assertTrue(
            "delete-deck dialog did not dismiss on Cancel",
            harness.waitGoneText("Delete \"$SEEDED_BIO_DECK\" and all its cards?"),
        )
        harness.waitText(SEEDED_BIO_DECK)
        assertTrue(
            "canceled delete removed deck from repository",
            harness.sync { harness.repository.getAllDecksImpl() }.any { it.name == SEEDED_BIO_DECK },
        )

        // Long-press Biology Deck -> Confirm Delete -> Undo restores deck and its card.
        harness.longPress(harness.waitText(SEEDED_BIO_DECK))
        harness.waitText("Delete \"$SEEDED_BIO_DECK\" and all its cards?")
        harness.clickDialogButton("Delete")
        assertTrue("deleted deck remained visible", harness.waitGoneText(SEEDED_BIO_DECK))
        assertTrue(
            "deleted deck still in repository before Undo",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness.sync { harness.repository.getAllDecksImpl() }.none { it.name == SEEDED_BIO_DECK }
            },
        )
        harness.waitText("Undo").click()
        harness.waitText(SEEDED_BIO_DECK)
        assertTrue(
            "Undo did not restore deck and card in repository",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                val restored =
                    harness.sync {
                        harness.repository.getAllDecksImpl().firstOrNull { it.name == SEEDED_BIO_DECK }
                    }
                restored != null && harness.sync { harness.repository.getNotesByDeckImpl(restored.id) }.size == 1
            },
        )

        // Confirm delete on History Deck without Undo removes it permanently.
        harness.longPress(harness.waitText(SEEDED_HISTORY_DECK))
        harness.waitText("Delete \"$SEEDED_HISTORY_DECK\" and all its cards?")
        harness.clickDialogButton("Delete")
        assertTrue("deleted History deck remained visible", harness.waitGoneText(SEEDED_HISTORY_DECK))
        assertTrue(
            "History deck still in repository after confirmed delete",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness.sync { harness.repository.getAllDecksImpl() }.none { it.name == SEEDED_HISTORY_DECK }
            },
        )
        harness.waitText(SEEDED_BIO_DECK)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val CANCELED_DECK_NAME = "Canceled Deck"
        private const val DECK_NAME = "Journey Deck Alpha"
        private const val SEEDED_BIO_DECK = "Biology Deck"
        private const val SEEDED_HISTORY_DECK = "History Deck"
    }
}
