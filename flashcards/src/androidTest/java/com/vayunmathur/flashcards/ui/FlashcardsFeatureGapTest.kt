package com.vayunmathur.flashcards.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.flashcards.data.CardState
import com.vayunmathur.flashcards.data.deleteCardsByDeckImpl
import com.vayunmathur.flashcards.data.deleteDeckImpl
import com.vayunmathur.flashcards.data.deleteNotesByDeckImpl
import com.vayunmathur.flashcards.data.deleteReviewLogsByDeckImpl
import com.vayunmathur.flashcards.data.getAllDecksImpl
import com.vayunmathur.flashcards.data.getAllNoteTypesImpl
import com.vayunmathur.flashcards.data.getCardsByDeckImpl
import com.vayunmathur.flashcards.data.getNotesByDeckImpl
import com.vayunmathur.flashcards.data.getReviewLogsByDeckOrderedImpl
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Feature journeys for Flashcards:
 * - Stats empty & post-review states, period tabs (Week/Month/Year), and deck filter chips
 * - Custom Study dialog modes, Cancel, Cram session, and preview-only persistence
 * - Import/Export: CSV export, APKG deck export, offline APKG round-trip import, collection export
 * - Note Types: list built-ins, create/edit/delete custom note type (Cancel & Confirm)
 * - Settings: sliders, Auto-play & Daily reminder switches, Reminder time dialog (Cancel & Save),
 *   Theme chips, Optimize FSRS feedback, Deck presets (Cancel/Save/Apply/Delete), persistence across relaunch
 */
@RunWith(AndroidJUnit4::class)
class FlashcardsFeatureGapTest {
    private val harness = FlashcardsTestHarness()

    @Test
    fun statsScreen_emptyAndSeededReviews_periodTabsAndDeckFilter() {
        harness.resetAppState()
        val deckAId = harness.seedDeck(STATS_DECK_A, position = 0.0)
        harness.seedDeck(STATS_DECK_B, position = 1.0)
        harness.seedBasicCard(
            deckId = deckAId,
            front = "Stats Question",
            back = "Stats Answer",
            guid = "0000000000000401",
        )
        harness.launchApp()

        // Empty stats state before any review has occurred.
        harness.waitText(FlashcardsTestHarness.STATS_TAB).click()
        harness.waitText("No reviews yet")
        harness.waitText("Study cards to see history")
        harness.waitText("Retention")
        harness.waitText("Reviews")
        harness.waitText("Streak")
        harness.waitText("Mature")

        // Complete one real review in Deck A so Stats receives a genuine today review log.
        harness.waitText(FlashcardsTestHarness.DECKS_TAB).click()
        harness.waitText(STATS_DECK_A).click()
        harness.waitText("Study").click()
        harness.waitText("Show answer").click()
        harness.waitText("Good").click()
        harness.waitText("All caught up!")
        harness.device.pressBack()
        harness.waitText("Stats Question")
        harness.device.pressBack()

        // Seeded stats state: summary metrics, review heatmap, period tabs, and deck filter chips.
        harness.waitText(FlashcardsTestHarness.STATS_TAB).click()
        harness.waitText("Review activity")
        harness.waitText("1 day")
        harness.waitText("All decks")
        harness.waitText(STATS_DECK_A)
        harness.waitText(STATS_DECK_B)

        // Switch period tabs Week / Month / Year.
        harness.waitText("Week").click()
        harness.waitText("Review activity")
        harness.waitText("Year").click()
        harness.waitText("Review activity")
        harness.waitText("Month").click()
        harness.waitText("Review activity")

        // Filter to Deck B (0 reviews) -> shows empty state; back to Deck A -> shows charts.
        harness.waitText(STATS_DECK_B).click()
        harness.waitText("No reviews yet")
        harness.waitText(STATS_DECK_A).click()
        harness.waitText("Review activity")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun customStudy_cancelAndCramMode_startsPreviewSession() {
        harness.resetAppState()
        val deckId = harness.seedDeck(CUSTOM_STUDY_DECK)
        harness.seedBasicCard(
            deckId = deckId,
            front = "Cram Front",
            back = "Cram Back",
            guid = "0000000000000402",
            state = CardState.REVIEW,
            dueDate = FlashcardsTestHarness.FUTURE_DUE_MS,
        )
        harness.launchApp()

        harness.waitText(CUSTOM_STUDY_DECK).click()
        harness.waitText("Cram Front")
        assertTrue(
            "Study should not show for future-due card",
            harness.waitGoneText("Study", FlashcardsTestHarness.SHORT_TIMEOUT_MS),
        )

        // Open Custom study from the accessible overflow button ("More"), verify controls, then Cancel.
        harness.waitDesc("More").click()
        harness.waitText("Custom study").click()
        harness.waitText("Study ahead")
        harness.waitText("Review lapses only")
        harness.waitText("New cards only")
        harness.waitText("Cram (ignore schedule)")
        harness.waitText("Card count")
        harness.waitText("Days ahead")
        harness.clickDialogButton("Cancel")
        assertTrue("Custom study dialog did not close on Cancel", harness.waitGoneText("Study ahead"))

        // Re-open Custom study, select Cram (Days ahead hides), and Start preview session.
        harness.waitDesc("More").click()
        harness.waitText("Custom study").click()
        harness.waitText("Cram (ignore schedule)").click()
        assertTrue(
            "Days ahead field should hide outside Study ahead mode",
            harness.waitGoneText("Days ahead", FlashcardsTestHarness.SHORT_TIMEOUT_MS),
        )
        harness.clickDialogButton("Start")

        harness.waitText("Cram Front")
        harness.waitText("Show answer").click()
        harness.waitTextContains("Cram Back")
        harness.waitText("Good").click()
        harness.waitText("All caught up!")

        // Cram is preview-only: card dueDate stays unchanged and no review log is written.
        val cards = harness.sync { harness.repository.getCardsByDeckImpl(deckId) }
        assertEquals(FlashcardsTestHarness.FUTURE_DUE_MS, cards.single().dueDate)
        assertTrue(
            "cram mode must not write persistent review logs",
            harness.sync { harness.repository.getReviewLogsByDeckOrderedImpl(deckId) }.isEmpty(),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun importExport_csvApkgAndCollectionExport_roundTripsImportedDeck() {
        harness.resetAppState()
        val deckId = harness.seedDeck(EXPORT_DECK)
        harness.seedBasicCard(
            deckId = deckId,
            front = "Alpha Front",
            back = "Alpha Back",
            guid = "0000000000000411",
            position = 1.0,
        )
        harness.seedBasicCard(
            deckId = deckId,
            front = "Beta Front",
            back = "Beta Back",
            guid = "0000000000000412",
            position = 2.0,
        )
        harness.launchApp()

        harness.waitText(EXPORT_DECK).click()
        harness.waitText("Alpha Front")
        harness.waitDesc("Upload")
        harness.waitDesc("Share")

        // Export CSV from deck overflow and verify generated CSV content.
        val csvFile = File(harness.sharedDecksDir(), "Export_Deck.csv")
        harness.waitDesc("More").click()
        harness.waitText("Export CSV").click()
        assertTrue(
            "Export CSV did not write Export_Deck.csv",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                csvFile.exists() && csvFile.length() > 0L
            },
        )
        harness.dismissExternalChooserIfOpen()
        val csvText = csvFile.readText()
        assertTrue("CSV missing header", csvText.contains("front,back"))
        assertTrue("CSV missing Alpha row", csvText.contains("Alpha Front,Alpha Back"))
        assertTrue("CSV missing Beta row", csvText.contains("Beta Front,Beta Back"))

        // Export APKG via toolbar Share action and verify ZIP archive exists.
        val apkgFile = File(harness.sharedDecksDir(), "Export_Deck.apkg")
        harness.waitDesc("Share").click()
        assertTrue(
            "Share deck did not write Export_Deck.apkg",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                apkgFile.exists() && apkgFile.length() > 4L
            },
        )
        harness.dismissExternalChooserIfOpen()
        val header = apkgFile.readBytes().take(2)
        assertEquals('P'.code.toByte(), header[0])
        assertEquals('K'.code.toByte(), header[1])

        // Offline round-trip import: copy exported .apkg, wipe decks, import via repository, verify UI.
        val importCopy = File(harness.targetContext.cacheDir, "roundtrip_import.apkg")
        apkgFile.copyTo(importCopy, overwrite = true)
        try {
            harness.sync {
                val repo = harness.repository
                for (deck in repo.getAllDecksImpl()) {
                    repo.deleteCardsByDeckImpl(deck.id)
                    repo.deleteNotesByDeckImpl(deck.id)
                    repo.deleteReviewLogsByDeckImpl(deck.id)
                    repo.deleteDeckImpl(deck)
                }
                repo.importApkg(harness.targetContext, Uri.fromFile(importCopy))
            }
        } finally {
            importCopy.delete()
        }

        harness.launchApp()
        harness.waitText(EXPORT_DECK).click()
        harness.waitText("Alpha Front")
        harness.waitText("Beta Front")
        val importedDeck =
            harness.sync {
                harness.repository.getAllDecksImpl().first { it.name == EXPORT_DECK }
            }
        assertEquals(2, harness.sync { harness.repository.getNotesByDeckImpl(importedDeck.id) }.size)

        // Export full collection from Settings -> Data -> Export collection.
        harness.device.pressBack()
        harness.seedDeck(SECOND_EXPORT_DECK, position = 1.0)
        harness.waitText(FlashcardsTestHarness.SETTINGS_TAB).click()
        harness.sharedDecksDir().deleteRecursively()
        val collectionApkg = File(harness.sharedDecksDir(), "collection.apkg")
        harness.scrollToText("Export collection").click()
        assertTrue(
            "Export collection did not write collection.apkg",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                collectionApkg.exists() && collectionApkg.length() > 4L
            },
        )
        harness.dismissExternalChooserIfOpen()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun noteTypes_listCreateEditAndDelete_cancelAndConfirm() {
        harness.resetAppState()
        harness.launchApp()

        harness.waitText(FlashcardsTestHarness.SETTINGS_TAB).click()
        harness.scrollToText("Manage note types").click()

        // Built-in note types are always listed; tapping Basic opens its editor.
        harness.waitText("Basic")
        harness.waitText("Basic (and reversed card)")
        harness.waitText("Cloze")
        harness.waitText("Basic").click()
        harness.waitText("Edit note type")
        harness.waitText("Standard")
        harness.waitText("Fields")
        harness.device.pressBack()

        // Create a custom note type via FAB.
        harness.waitDesc("Add").click()
        harness.waitText("New note type")
        val createFields =
            harness.device.wait(
                Until.findObjects(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("note type editor name field missing", createFields)
        createFields!![0].click()
        createFields[0].setText(CUSTOM_NOTE_TYPE)
        harness.waitDesc("Save").click()
        harness.waitText(CUSTOM_NOTE_TYPE)

        // Rename/edit the custom note type.
        harness.waitText(CUSTOM_NOTE_TYPE).click()
        harness.waitText("Edit note type")
        harness.waitText(CUSTOM_NOTE_TYPE)
        val editFields =
            harness.device.wait(
                Until.findObjects(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("note type rename field missing", editFields)
        editFields!![0].click()
        editFields[0].setText(RENAMED_NOTE_TYPE)
        harness.waitDesc("Save").click()
        harness.waitText(RENAMED_NOTE_TYPE)

        // Delete custom note type: Cancel keeps it, Confirm removes it.
        harness.waitDesc("Delete").click()
        harness.waitText("Delete \"$RENAMED_NOTE_TYPE\" and its 0 notes?")
        harness.clickDialogButton("Cancel")
        assertTrue(
            "delete note-type dialog did not dismiss on Cancel",
            harness.waitGoneText("Delete \"$RENAMED_NOTE_TYPE\" and its 0 notes?"),
        )
        harness.waitText(RENAMED_NOTE_TYPE)

        harness.waitDesc("Delete").click()
        harness.waitText("Delete \"$RENAMED_NOTE_TYPE\" and its 0 notes?")
        harness.clickDialogButton("Delete")
        assertTrue("deleted note type stayed visible", harness.waitGoneText(RENAMED_NOTE_TYPE))
        assertTrue(
            "deleted note type remained in repository",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness
                    .sync { harness.repository.getAllNoteTypesImpl() }
                    .none { it.name == RENAMED_NOTE_TYPE }
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_togglesReminderThemeOptimizeAndPresets_persistAcrossRelaunch() {
        harness.resetAppState()
        harness.launchApp()

        harness.waitText(FlashcardsTestHarness.SETTINGS_TAB).click()
        harness.waitText("Desired retention")
        harness.waitText("New cards per day")
        harness.waitText("Max reviews per day")

        // Toggle Auto-play audio ON and verify DataStore persistence.
        harness.waitText("Auto-play audio").click()
        assertTrue(
            "Auto-play toggle did not persist",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness.sync { harness.dataStore.getBooleanAwait(FlashcardsViewModel.KEY_AUTO_PLAY) }
            },
        )

        // Toggle Daily reminder ON and verify DataStore persistence.
        harness.scrollToText("Daily reminder").click()
        assertTrue(
            "Daily reminder toggle did not persist",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness.sync { harness.dataStore.getBooleanAwait(FlashcardsViewModel.KEY_REMINDER_ENABLED) }
            },
        )

        // Open Reminder time dialog once the row becomes enabled: Cancel dismisses, Save persists.
        harness.scrollToText("Reminder time")
        assertTrue(
            "Reminder time row never became clickable after enabling reminder",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.clickable(true).hasDescendant(By.text("Reminder time"))) != null ||
                    harness.device.findObject(By.text("Reminder time").clickable(true)) != null
            },
        )
        harness.scrollToText("Reminder time").click()
        harness.waitText("Cancel")
        harness.clickDialogButton("Cancel")
        assertTrue("Reminder time dialog did not close on Cancel", harness.waitGoneText("Cancel"))
        harness.scrollToText("Reminder time").click()
        harness.clickDialogButton("Save")
        assertTrue("Reminder time dialog did not close on Save", harness.waitGoneText("Save"))

        // Switch Appearance theme to Dark and verify DataStore persistence.
        harness.scrollToText("Dark").click()
        assertTrue(
            "Dark theme mode did not persist",
            harness.pollUntil(FlashcardsTestHarness.CONTENT_TIMEOUT_MS) {
                harness.sync { harness.dataStore.getLongAwait(FlashcardsViewModel.KEY_THEME_MODE) } == 2L
            },
        )

        // Trigger Optimize FSRS parameters -> reports not enough reviews cleanly.
        harness.scrollToText("Optimize FSRS parameters").click()
        harness.waitTextContains("Not enough reviews")

        // Deck presets: Cancel leaves none, Save adds preset, Apply works.
        harness.scrollToText("Save preset").click()
        harness.waitText("Preset name")
        harness.clickDialogButton("Cancel")
        assertTrue("Preset dialog did not dismiss on Cancel", harness.waitGoneText("Preset name"))

        harness.scrollToText("Save preset").click()
        val presetField =
            harness.device.wait(
                Until.findObject(By.clazz(FlashcardsTestHarness.EDIT_TEXT_CLASS)),
                FlashcardsTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("preset name field never appeared", presetField)
        presetField!!.click()
        presetField.setText(PRESET_NAME)
        harness.clickDialogButton("Save")
        harness.scrollToText(PRESET_NAME)
        harness.scrollToText("Apply preset").click()

        // Relaunch and confirm toggled settings, theme, and saved preset survived cold restart.
        harness.launchApp()
        harness.waitText(FlashcardsTestHarness.SETTINGS_TAB).click()
        assertTrue(
            "Auto-play did not survive relaunch",
            harness.sync { harness.dataStore.getBooleanAwait(FlashcardsViewModel.KEY_AUTO_PLAY) },
        )
        assertTrue(
            "Daily reminder did not survive relaunch",
            harness.sync { harness.dataStore.getBooleanAwait(FlashcardsViewModel.KEY_REMINDER_ENABLED) },
        )
        assertEquals(
            2L,
            harness.sync { harness.dataStore.getLongAwait(FlashcardsViewModel.KEY_THEME_MODE) },
        )
        harness.scrollToText(PRESET_NAME)
        harness.waitDesc("Delete").click()
        assertTrue("deleted preset remained visible", harness.waitGoneText(PRESET_NAME))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val STATS_DECK_A = "Stats Deck Alpha"
        private const val STATS_DECK_B = "Stats Deck Beta"
        private const val CUSTOM_STUDY_DECK = "Custom Study Deck"
        private const val EXPORT_DECK = "Export Deck"
        private const val SECOND_EXPORT_DECK = "Collection Companion Deck"
        private const val CUSTOM_NOTE_TYPE = "Vocab Model"
        private const val RENAMED_NOTE_TYPE = "Vocab Model Renamed"
        private const val PRESET_NAME = "Daily Study Preset"
    }
}
