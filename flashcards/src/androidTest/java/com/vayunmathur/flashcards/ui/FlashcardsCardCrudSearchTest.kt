package com.vayunmathur.flashcards.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.flashcards.data.CardState
import com.vayunmathur.flashcards.data.ReviewLog
import com.vayunmathur.flashcards.data.getCardsByDeckImpl
import com.vayunmathur.flashcards.data.getNotesByDeckImpl
import com.vayunmathur.flashcards.data.getReviewLogsByDeckOrderedImpl
import com.vayunmathur.flashcards.data.insertReviewLogImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Card CRUD, search/tag filtering, and bulk multi-selection journeys:
 * - Add, edit, suspend/unsuspend, and delete card (with Undo) from NoteEditScreen
 * - Search bar filtering, no-matching-cards empty state, clear search, and tag chip filtering
 * - Multi-select bulk actions & dialogs (Add tag, Remove tag, Suspend/Unsuspend,
 *   Reset scheduling Cancel & Confirm, Move to deck Cancel & Pick, Bulk Delete)
 */
@RunWith(AndroidJUnit4::class)
class FlashcardsCardCrudSearchTest {
    private val harness = FlashcardsTestHarness()

    @Test
    fun addEditSuspendAndDeleteCard_fromEditor_withUndo() {
        harness.resetAppState()
        val deckId = harness.seedDeck(VOCAB_DECK)
        harness.launchApp()

        harness.waitText(VOCAB_DECK).click()
        harness.waitText("No cards yet")
        harness.waitText("Tap + to add or import cards")

        // Add card with front, back, and tag.
        harness.waitClickableDesc("Add").click()
        harness.waitText("New card")
        harness.waitText("Basic")
        val createFields =
            harness.device.wait(
                Until.findObjects(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("card editor fields never appeared", createFields)
        assertTrue("expected front, back, and tags fields", createFields!!.size >= 3)
        createFields[0].click()
        createFields[0].setText("Hola")
        createFields[1].click()
        createFields[1].setText("Hello")
        createFields[2].click()
        createFields[2].setText("greeting")
        harness.waitDesc("Save").click()

        harness.waitText("Hola")
        harness.waitText("Hello")
        harness.waitText("greeting")
        harness.waitText("Study")

        // Edit card: wait for DB hydration before modifying fields & tags.
        harness.waitText("Hola").click()
        harness.waitText("Edit card")
        harness.waitText("Hola")
        val editFields =
            harness.device.wait(
                Until.findObjects(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("edit fields never appeared", editFields)
        assertTrue("expected front, back, and tags fields on edit", editFields!!.size >= 3)
        editFields[0].click()
        editFields[0].setText("Hola Updated")
        editFields[1].click()
        editFields[1].setText("Hello Updated")
        editFields[2].click()
        editFields[2].setText("greeting spanish")
        harness.waitDesc("Save").click()

        harness.waitText("Hola Updated")
        harness.waitText("Hello Updated")
        harness.waitText("spanish")

        // Suspend from editor -> verify icon switches to Restore and list shows Suspended badge.
        harness.waitText("Hola Updated").click()
        harness.waitText("Edit card")
        harness.waitText("Hola Updated")
        harness.waitDesc("Hide").click()
        harness.waitDesc("Restore")
        harness.device.pressBack()
        harness.waitText("Suspended")
        assertTrue(
            "Study should disappear when only card is suspended",
            harness.waitGoneText("Study", FlashcardsTestHarness.SHORT_TIMEOUT_MS),
        )

        // Unsuspend from editor -> Suspended badge clears and Study returns.
        harness.waitText("Hola Updated").click()
        harness.waitText("Edit card")
        harness.waitText("Hola Updated")
        harness.waitDesc("Restore").click()
        harness.waitDesc("Hide")
        harness.device.pressBack()
        assertTrue(
            "Suspended badge did not clear after unsuspend",
            harness.waitGoneText("Suspended", FlashcardsTestHarness.SHORT_TIMEOUT_MS),
        )
        harness.waitText("Study")

        // Delete from editor -> Undo restores -> Delete again permanently empties deck.
        harness.waitText("Hola Updated").click()
        harness.waitText("Edit card")
        harness.waitText("Hola Updated")
        harness.waitDesc("Delete").click()
        harness.waitText("No cards yet")
        harness.waitText("Undo").click()
        harness.waitText("Hola Updated")

        harness.waitText("Hola Updated").click()
        harness.waitText("Edit card")
        harness.waitText("Hola Updated")
        harness.waitDesc("Delete").click()
        harness.waitText("No cards yet")
        assertTrue(
            "deleted note still in repository",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness.sync { harness.repository.getNotesByDeckImpl(deckId) }.isEmpty()
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun searchAndTagFilter_filtersNoMatchesAndClears() {
        harness.resetAppState()
        val deckId = harness.seedDeck(SCIENCE_DECK)
        harness.seedBasicCard(
            deckId = deckId,
            front = "Photosynthesis",
            back = "Plants convert sunlight",
            tags = "bio",
            guid = "0000000000000301",
            position = 1.0,
        )
        harness.seedBasicCard(
            deckId = deckId,
            front = "Mitosis",
            back = "Cell division",
            tags = "bio",
            guid = "0000000000000302",
            position = 2.0,
        )
        harness.seedBasicCard(
            deckId = deckId,
            front = "Gravity",
            back = "Mass attraction",
            tags = "physics",
            guid = "0000000000000303",
            position = 3.0,
        )
        harness.launchApp()

        harness.waitText(SCIENCE_DECK).click()
        harness.waitText("Photosynthesis")
        harness.waitText("Mitosis")
        harness.waitText("Gravity")

        // Search matching one card.
        val searchField =
            harness.device.wait(
                Until.findObject(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("note list search bar never appeared", searchField)
        searchField!!.click()
        searchField.setText("Gravity")
        harness.waitText("Gravity")
        assertTrue("non-matching card stayed visible during search", harness.waitGoneText("Photosynthesis"))

        // Search matching zero cards -> "No matching cards".
        val activeSearch =
            harness.device.wait(
                Until.findObject(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("search field missing while active", activeSearch)
        activeSearch!!.setText("NoSuchFlashcardTerm")
        harness.waitText("No matching cards")

        // Clear search via trailing Close icon -> all cards return.
        harness.waitDesc("Close").click()
        harness.waitText("Photosynthesis")
        harness.waitText("Mitosis")
        harness.waitText("Gravity")

        // Tag chip filter: tap "bio" -> hides "Gravity"; tap again -> restores "Gravity".
        harness.waitText("bio").click()
        harness.waitText("Photosynthesis")
        harness.waitText("Mitosis")
        assertTrue("untagged card stayed visible under bio filter", harness.waitGoneText("Gravity"))
        harness.waitText("bio").click()
        harness.waitText("Gravity")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun bulkSelection_tagResetSuspendMoveAndDelete_cancelAndConfirm() {
        harness.resetAppState()
        val sourceDeckId = harness.seedDeck(SOURCE_DECK, position = 0.0)
        val targetDeckId = harness.seedDeck(TARGET_DECK, position = 1.0)
        val (_, card1Id) =
            harness.seedBasicCard(
                deckId = sourceDeckId,
                front = "Bulk Card One",
                back = "Bulk Answer One",
                guid = "0000000000000311",
                position = 1.0,
                state = CardState.REVIEW,
                dueDate = FlashcardsTestHarness.FUTURE_DUE_MS,
            )
        harness.seedBasicCard(
            deckId = sourceDeckId,
            front = "Bulk Card Two",
            back = "Bulk Answer Two",
            guid = "0000000000000312",
            position = 2.0,
        )
        harness.sync {
            harness.repository.insertReviewLogImpl(
                ReviewLog(
                    cardId = card1Id,
                    deckId = sourceDeckId,
                    reviewedAt = FlashcardsTestHarness.FIXED_MOD_SECONDS * 1_000L,
                    grade = 3,
                    elapsedDays = 0.0,
                    scheduledDays = 4.0,
                    state = CardState.REVIEW,
                ),
            )
        }
        harness.launchApp()

        harness.waitText(SOURCE_DECK).click()
        harness.waitText("Bulk Card One")
        harness.waitText("Bulk Card Two")

        // Add tag: Cancel leaves tags unchanged, Save persists the tag.
        harness.longPress(harness.waitText("Bulk Card One"))
        harness.waitText("1 selected")
        harness.waitDesc("More").click()
        harness.waitText("Add tag").click()
        harness.waitText("Tag")
        harness.clickDialogButton("Cancel")
        assertTrue("Add tag dialog did not dismiss on Cancel", harness.waitGoneText("Add tag"))

        harness.longPress(harness.waitText("Bulk Card One"))
        harness.waitText("1 selected")
        harness.waitDesc("More").click()
        harness.waitText("Add tag").click()
        val addTagField =
            harness.device.wait(
                Until.findObject(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("tag input field never appeared", addTagField)
        addTagField!!.click()
        addTagField.setText("exam")
        harness.clickDialogButton("Save")
        harness.waitText("exam")

        // Remove tag via selection overflow.
        harness.longPress(harness.waitText("Bulk Card One"))
        harness.waitText("1 selected")
        harness.waitDesc("More").click()
        harness.waitText("Remove tag").click()
        val removeTagField =
            harness.device.wait(
                Until.findObject(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("remove-tag input field never appeared", removeTagField)
        removeTagField!!.click()
        removeTagField.setText("exam")
        harness.clickDialogButton("Save")
        assertTrue("exam tag chip remained after removal", harness.waitGoneText("exam"))

        // Reset scheduling: Cancel keeps REVIEW state, Confirm resets to NEW and clears logs.
        harness.longPress(harness.waitText("Bulk Card One"))
        harness.waitText("1 selected")
        harness.waitDesc("More").click()
        harness.waitText("Reset scheduling").click()
        harness.waitText("Reset cards to new and clear history?")
        harness.clickDialogButton("Cancel")
        assertTrue(
            "Reset scheduling dialog did not dismiss on Cancel",
            harness.waitGoneText("Reset cards to new and clear history?"),
        )
        assertEquals(
            CardState.REVIEW,
            harness.sync {
                harness.repository
                    .getCardsByDeckImpl(sourceDeckId)
                    .first { it.id == card1Id }
                    .state
            },
        )

        harness.longPress(harness.waitText("Bulk Card One"))
        harness.waitText("1 selected")
        harness.waitDesc("More").click()
        harness.waitText("Reset scheduling").click()
        harness.waitText("Reset cards to new and clear history?")
        harness.clickDialogButton("Reset scheduling")
        assertTrue(
            "Reset scheduling did not reset card to NEW and clear logs",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                val card =
                    harness.sync {
                        harness.repository.getCardsByDeckImpl(sourceDeckId).first { it.id == card1Id }
                    }
                val logs = harness.sync { harness.repository.getReviewLogsByDeckOrderedImpl(sourceDeckId) }
                card.state == CardState.NEW && logs.isEmpty()
            },
        )

        // Bulk suspend and unsuspend.
        harness.longPress(harness.waitText("Bulk Card One"))
        harness.waitText("1 selected")
        harness.waitDesc("Hide").click()
        harness.waitText("Suspended")

        harness.longPress(harness.waitText("Bulk Card One"))
        harness.waitText("1 selected")
        harness.waitDesc("More").click()
        harness.waitText("Unsuspend").click()
        assertTrue("Suspended badge remained after bulk unsuspend", harness.waitGoneText("Suspended"))

        // Move to deck: Cancel keeps card in Source Deck, picking Target Deck moves it.
        harness.longPress(harness.waitText("Bulk Card One"))
        harness.waitText("1 selected")
        harness.waitDesc("Open folder").click()
        harness.waitText("Move to deck")
        harness.waitText(TARGET_DECK)
        harness.clickDialogButton("Cancel")
        assertTrue("Move to deck dialog did not dismiss on Cancel", harness.waitGoneText("Move to deck"))
        harness.waitText("Bulk Card One")

        harness.longPress(harness.waitText("Bulk Card One"))
        harness.waitText("1 selected")
        harness.waitDesc("Open folder").click()
        harness.waitText("Move to deck")
        harness.waitText(TARGET_DECK).click()
        assertTrue("moved card stayed in Source Deck", harness.waitGoneText("Bulk Card One"))
        assertTrue(
            "moved card did not arrive in Target Deck",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness
                    .sync { harness.repository.getNotesByDeckImpl(targetDeckId) }
                    .any { it.sortField == "Bulk Card One" }
            },
        )

        // Bulk delete remaining card in Source Deck.
        harness.longPress(harness.waitText("Bulk Card Two"))
        harness.waitText("1 selected")
        harness.waitDesc("Delete").click()
        harness.waitText("No cards yet")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val VOCAB_DECK = "Vocabulary"
        private const val SCIENCE_DECK = "Science"
        private const val SOURCE_DECK = "Source Deck"
        private const val TARGET_DECK = "Target Deck"
    }
}
