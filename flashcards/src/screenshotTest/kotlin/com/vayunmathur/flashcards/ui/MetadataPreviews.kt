package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.flashcards.data.FIELD_SEPARATOR
import com.vayunmathur.flashcards.data.Deck
import com.vayunmathur.flashcards.data.Note
import com.vayunmathur.flashcards.ui.DailyStat
import com.vayunmathur.flashcards.ui.DeckListActions
import com.vayunmathur.flashcards.ui.DeckListUiState
import com.vayunmathur.flashcards.ui.DeckOption
import com.vayunmathur.flashcards.ui.DeckSummary
import com.vayunmathur.flashcards.domain.Grade
import com.vayunmathur.flashcards.ui.NoteEditActions
import com.vayunmathur.flashcards.ui.NoteEditUiState
import com.vayunmathur.flashcards.ui.NoteListActions
import com.vayunmathur.flashcards.ui.NoteListUiState
import com.vayunmathur.flashcards.ui.NoteTypeEditActions
import com.vayunmathur.flashcards.ui.NoteTypeEditUiState
import com.vayunmathur.flashcards.ui.NoteTypeListActions
import com.vayunmathur.flashcards.ui.NoteTypeListUiState
import com.vayunmathur.flashcards.ui.NoteTypeSummary
import com.vayunmathur.flashcards.ui.SettingsActions
import com.vayunmathur.flashcards.ui.SettingsUiState
import com.vayunmathur.flashcards.ui.TemplateDraft
import com.vayunmathur.flashcards.ui.dialogs.AddDeckDialog
import com.vayunmathur.flashcards.ui.dialogs.CustomStudyDialog
import com.vayunmathur.flashcards.ui.dialogs.DeleteDeckDialog
import com.vayunmathur.flashcards.ui.dialogs.DeleteNoteTypeDialog
import com.vayunmathur.flashcards.ui.dialogs.MoveDeckDialog
import com.vayunmathur.flashcards.ui.dialogs.PresetNameDialog
import com.vayunmathur.flashcards.ui.dialogs.ReminderTimeDialog
import com.vayunmathur.flashcards.ui.dialogs.ResetSchedulingDialog
import com.vayunmathur.flashcards.ui.dialogs.TagDialog
import com.vayunmathur.flashcards.ui.NoteRow
import com.vayunmathur.flashcards.ui.NoteTypeConfig
import com.vayunmathur.flashcards.ui.ReviewActions
import com.vayunmathur.flashcards.ui.ReviewUiState
import com.vayunmathur.flashcards.ui.StatsActions
import com.vayunmathur.flashcards.ui.StatsUiState
import com.vayunmathur.library.ui.DynamicTheme
import java.time.LocalDate

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop/tablet window — comfortably above the 840dp expanded-width threshold. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/**
 * Store listing images for `:flashcards`. See `common-conventions-preview-metadata`.
 *
 * Each preview needs @PreviewTest as well as @Preview: @Preview alone renders in Studio but
 * is not collected as a screenshot test. Previews must also be class members, not top-level
 * functions. Order comes from the function names (Preview1…, Preview2…).
 *
 * Everything here is a literal — no ViewModel, no database, no device — which is also what
 * makes the images reproducible from a clean checkout.
 */
class MetadataPreviews {

    private val deckSamples = listOf(
        DeckSummary(Deck(id = 1, name = "Spanish Vocabulary", position = 0.0), dueCount = 12, newCount = 8, totalCount = 84, mastery = 0.62f),
        DeckSummary(Deck(id = 2, name = "World Capitals", position = 1.0), dueCount = 5, newCount = 0, totalCount = 50, mastery = 0.80f),
        DeckSummary(Deck(id = 3, name = "Kotlin Idioms", position = 2.0), dueCount = 0, newCount = 0, totalCount = 30, mastery = 1.0f),
        DeckSummary(Deck(id = 4, name = "Anatomy 101", position = 3.0), dueCount = 23, newCount = 15, totalCount = 120, mastery = 0.35f),
        DeckSummary(Deck(id = 5, name = "Guitar Chords", position = 4.0), dueCount = 3, newCount = 2, totalCount = 18, mastery = 0.55f),
    )

    private fun note(id: Long, front: String, back: String, cards: Int = 1) = NoteRow(
        note = Note(
            id = id,
            noteTypeId = 1,
            deckId = 1,
            guid = "g$id",
            flds = "$front$FIELD_SEPARATOR$back",
            sortField = front,
            position = id.toDouble(),
        ),
        cardCount = cards,
    )

    private val noteSamples = listOf(
        note(1, "la **manzana**", "the apple"),
        note(2, "el perro", "the dog", cards = 2),
        note(3, "la biblioteca", "the library"),
        note(4, "el aeropuerto", "the airport"),
        note(5, "la playa", "the beach"),
    )

    @PreviewTest
    @Preview(name = "1-decks", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Decks() {
        DynamicTheme(darkTheme = true) {
            DeckListScreen(
                state = DeckListUiState(decks = deckSamples),
                actions = DeckListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-review", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Review() {
        DynamicTheme(darkTheme = true) {
            ReviewScreen(
                state = ReviewUiState(
                    front = "la biblioteca",
                    back = "the library",
                    remaining = 12,
                    done = false,
                    newCount = 4,
                    learningCount = 2,
                    reviewCount = 6,
                    progress = 0.4f,
                    intervalLabels = mapOf(
                        Grade.AGAIN to "1m",
                        Grade.HARD to "10m",
                        Grade.GOOD to "4d",
                        Grade.EASY to "9d",
                    ),
                ),
                actions = ReviewActions.Noop,
                initialRevealed = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-cards", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Cards() {
        DynamicTheme(darkTheme = true) {
            NoteListScreen(
                state = NoteListUiState(
                    deckName = "Spanish Vocabulary",
                    notes = noteSamples,
                    dueCount = 12,
                ),
                actions = NoteListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-stats", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Stats() {
        val today = LocalDate.of(2025, 6, 15).toEpochDay()
        val counts = listOf(6, 14, 9, 21, 3, 17, 11, 25, 8, 19, 13, 22, 7, 16)
        val daily = counts.mapIndexed { i, c -> DailyStat(today - (counts.size - 1 - i), c) }
        val forecast = (0 until 30).map { DailyStat(today + it, (it * 7 + 3) % 18) }
        val retention = listOf(
            "≤1" to 0.72f, "2–3" to 0.81f, "4–7" to 0.88f,
            "8–14" to 0.91f, "15–30" to 0.86f, "31+" to 0.79f,
        )
        DynamicTheme(darkTheme = true) {
            StatsScreen(
                state = StatsUiState(
                    deckOptions = listOf(
                        DeckOption(null, "All decks"),
                        DeckOption(1, "Spanish Vocabulary"),
                    ),
                    selectedDeckId = null,
                    daily = daily,
                    totalReviews = 191,
                    retentionPct = 91,
                    streakDays = 14,
                    matureCards = 52,
                    totalCards = 84,
                    forecast = forecast,
                    retentionBuckets = retention,
                    heatmap = daily,
                ),
                actions = StatsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-note-edit", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5NoteEdit() {
        DynamicTheme(darkTheme = true) {
            NoteEditScreen(
                state = NoteEditUiState(
                    initialNoteTypeId = 1,
                    initialDeckId = 1,
                    initialFieldValues = listOf("la biblioteca", "the library"),
                    initialTags = "spanish nouns",
                    isNew = false,
                    noteTypes = listOf(
                        NoteTypeConfig(1, "Basic", listOf("Front", "Back")),
                        NoteTypeConfig(3, "Cloze", listOf("Text", "Back Extra")),
                    ),
                    decks = listOf(DeckOption(1, "Spanish Vocabulary")),
                ),
                actions = NoteEditActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview6Expanded() {
        // Medium widths pair the deck list with its cards: the detail no longer covers
        // the list, so the listing captures both side by side.
        DynamicTheme(darkTheme = true) {
            Row(Modifier.fillMaxSize()) {
                androidx.compose.foundation.layout.Box(Modifier.weight(0.45f)) {
                    DeckListScreen(
                        state = DeckListUiState(decks = deckSamples),
                        actions = DeckListActions.Noop,
                    )
                }
                androidx.compose.foundation.layout.Box(Modifier.weight(0.55f)) {
                    NoteListScreen(
                        state = NoteListUiState(
                            deckName = "Spanish Vocabulary",
                            notes = noteSamples,
                            dueCount = 12,
                        ),
                        actions = NoteListActions.Noop,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "7-settings", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Settings() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state = SettingsUiState(
                    desiredRetention = 0.9,
                    newPerDay = 20,
                    maxReviews = 200,
                    reminderEnabled = true,
                    reminderHour = 20,
                    reminderMinute = 30,
                ),
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-note-type-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8NoteTypeList() {
        DynamicTheme(darkTheme = true) {
            NoteTypeListScreen(
                state = NoteTypeListUiState(
                    noteTypes = listOf(
                        NoteTypeSummary(1, "Basic", 2, 1, 84, false),
                        NoteTypeSummary(2, "Basic (reversed)", 2, 2, 84, false),
                        NoteTypeSummary(3, "Cloze", 1, 1, 12, true),
                        NoteTypeSummary(9, "Custom", 3, 2, 0, false),
                    ),
                ),
                actions = NoteTypeListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "9-note-type-edit", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9NoteTypeEdit() {
        DynamicTheme(darkTheme = true) {
            NoteTypeEditScreen(
                state = NoteTypeEditUiState(
                    id = 9,
                    name = "Custom",
                    fields = listOf("Front", "Back", "Hint"),
                    templates = listOf(TemplateDraft("Card 1", "{{Front}}", "{{Front}}<hr>{{Back}}")),
                    isNew = false,
                ),
                actions = NoteTypeEditActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-card-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10CardList() {
        DynamicTheme(darkTheme = true) {
            NoteListScreen(
                state = NoteListUiState(
                    deckName = "Spanish Vocabulary",
                    notes = noteSamples,
                    dueCount = 12,
                ),
                actions = NoteListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-add-deck-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11AddDeckDialog() {
        DynamicTheme(darkTheme = true) {
            AddDeckDialog(onAdd = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "12-delete-deck-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12DeleteDeckDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteDeckDialog(deckName = "Spanish Vocabulary", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "13-custom-study-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview13CustomStudyDialog() {
        DynamicTheme(darkTheme = true) {
            CustomStudyDialog(onStart = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "14-move-notes-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview14MoveNotesDialog() {
        DynamicTheme(darkTheme = true) {
            MoveDeckDialog(
                decks = listOf(DeckOption(2, "World Capitals"), DeckOption(3, "Kotlin Idioms")),
                onPick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "15-tag-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview15TagDialog() {
        DynamicTheme(darkTheme = true) {
            TagDialog(title = "Add tag", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "16-reset-scheduling-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview16ResetSchedulingDialog() {
        DynamicTheme(darkTheme = true) {
            ResetSchedulingDialog(onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "17-delete-note-type-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview17DeleteNoteTypeDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteNoteTypeDialog(name = "Custom", noteCount = 0, onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "18-preset-name-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview18PresetNameDialog() {
        DynamicTheme(darkTheme = true) {
            PresetNameDialog(onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "19-reminder-time-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview19ReminderTimeDialog() {
        DynamicTheme(darkTheme = true) {
            ReminderTimeDialog(initialHour = 20, initialMinute = 30, onConfirm = { _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "20-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview20Loading() {
        DynamicTheme(darkTheme = true) {
            FlashcardsLoadingScreen(onAddDeck = {})
        }
    }
}
