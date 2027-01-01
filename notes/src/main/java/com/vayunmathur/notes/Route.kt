@file:Suppress("MaxLineLength")

package com.vayunmathur.notes

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

// SCREENSHOT COVERAGE EXCEPTION: ExternalNote: external note opens a shared/dropped file URI through the ViewModel; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: InkEditor: ink editor draws on Room-backed block state with a stylus canvas; no stateless slice for Layoutlib

/** Navigation destinations for the notes app. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination shown until the initial notes query emits. */
    @Serializable
    data object Loading : Route

    /** Notes list destination. */
    @Serializable
    data object NotesList : Route

    /** Single-screen swipeable daily journal destination (opens automatically to today). */
    @Serializable
    data object Journal : Route

    /** Calendar-style date picker dialog for choosing a journal day (today or past only). */
    @Serializable
    data class JournalDatePickerDialog(
        val initialDateIso: String,
        val maxDateIso: String,
    ) : Route

    /** Note editor destination for the note with the given id. */
    @Serializable
    data class Note(
        val id: Long,
    ) : Route

    /** External note destination opened from a shared or dropped file URI. */
    @Serializable
    data class ExternalNote(
        val uri: String,
    ) : Route

    /**
     * Full-screen ink editor for one ink block. Block ids are the stable
     * [com.vayunmathur.notes.data.NoteBlock.id] values (UUID strings), so
     * [blockId] is a String, not a Long.
     */
    @Serializable
    data class InkEditor(
        val noteId: Long,
        val blockId: String,
    ) : Route

    /** Rename dialog destination for the tag named [tag] (long-press on its filter chip). */
    @Serializable
    data class RenameTagDialog(
        val tag: String,
    ) : Route

    /** Delete confirmation dialog destination for the tag named [tag]. */
    @Serializable
    data class DeleteTagDialog(
        val tag: String,
    ) : Route

    /**
     * Delete confirmation dialog destination for one or more notes.
     *
     * [noteIds] carries persisted database ids; [syncIds] carries stable sync
     * ids so an unsaved draft tapped during the editor's debounce window is
     * still cancelled cleanly without resurrecting on dispose.
     */
    @Serializable
    data class DeleteNoteDialog(
        val noteIds: List<Long>,
        val syncIds: List<String> = emptyList(),
        val noteTitle: String = "",
        val popNoteRoute: Boolean = false,
    ) : Route
}
