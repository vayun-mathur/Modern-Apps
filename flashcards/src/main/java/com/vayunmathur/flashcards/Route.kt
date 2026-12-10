package com.vayunmathur.flashcards

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for decks, notes, note types, review, and stats. */
@Serializable
sealed interface Route : NavKey {
    /** Startup placeholder shown while initial decks and cards load from Room. */
    @Serializable
    data object Loading : Route

    /** The deck-list tab (sibling route, the start destination). */
    @Serializable
    data object Decks : Route

    /** The settings tab (sibling route). */
    @Serializable
    data object Settings : Route

    /**
     * The review-statistics screen: both a sibling tab and a destination
     * pushed over a deck's note list (NoteListPage.openStats) — one route
     * for both, not a tab duplicate.
     */
    @Serializable
    data object Stats : Route

    /** The note-type management list. */
    @Serializable
    data object NoteTypeList : Route

    /** The editor for the note type identified by [noteTypeId]. */
    @Serializable
    data class NoteTypeEdit(val noteTypeId: Long) : Route

    /** The note list for the deck identified by [deckId]. */
    @Serializable
    data class CardList(val deckId: Long) : Route

    /** The editor for note [noteId] in deck [deckId]. */
    @Serializable
    data class NoteEdit(val deckId: Long, val noteId: Long) : Route

    /** A review session for deck [deckId] with its study mode and limits. */
    @Serializable
    data class Review(
        val deckId: Long,
        val mode: Int = 0,
        val count: Int = 20,
        val daysAhead: Int = 3,
        val tags: List<String> = emptyList(),
    ) : Route

    /** Add-deck dialog (FAB on [Decks]); creating the deck happens in the entry. */
    @Serializable
    data object AddDeckDialog : Route

    /** Delete-deck confirmation for deck [deckId] named [deckName]. */
    @Serializable
    data class DeleteDeckDialog(val deckId: Long, val deckName: String) : Route

    /** Custom-study dialog for deck [deckId], filtered to [tags] when non-empty. */
    @Serializable
    data class CustomStudyDialog(val deckId: Long, val tags: List<String> = emptyList()) : Route

    /** Move-to-deck picker for notes [noteIds] of deck [deckId]. */
    @Serializable
    data class MoveNotesDialog(val deckId: Long, val noteIds: List<Long>) : Route

    /** Add/remove-tag dialog for notes [noteIds]; [addTag] picks add vs remove. */
    @Serializable
    data class TagDialog(val noteIds: List<Long>, val addTag: Boolean) : Route

    /** Reset-scheduling confirmation for notes [noteIds]. */
    @Serializable
    data class ResetSchedulingDialog(val noteIds: List<Long>) : Route

    /** Delete-note-type confirmation for note type [noteTypeId] named [name] with [noteCount] notes. */
    @Serializable
    data class DeleteNoteTypeDialog(val noteTypeId: Long, val name: String, val noteCount: Int) : Route

    /** Save-preset name dialog (from [Settings]). */
    @Serializable
    data object PresetNameDialog : Route

    /** Reminder-time picker dialog, seeded with [initialHour]:[initialMinute]. */
    @Serializable
    data class ReminderTimeDialog(val initialHour: Int, val initialMinute: Int) : Route
}
