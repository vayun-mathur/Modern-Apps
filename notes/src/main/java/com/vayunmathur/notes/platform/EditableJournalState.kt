package com.vayunmathur.notes.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.domain.hasJournalContent
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

/**
 * Editable state for one daily journal entry identified by its ISO-8601 [dateIso].
 *
 * Unlike regular notes, opening or swiping past an empty day never inserts a row:
 * persistence begins only once the entry carries non-empty content (or when
 * [ensurePersisted] is called before launching the full-screen ink editor).
 */
class EditableJournalState(
    val dateIso: String,
    val note: Note,
    val hasLoaded: Boolean,
    val setNote: (Note) -> Unit,
    val flushNow: () -> Unit,
    val ensurePersisted: () -> Unit,
)

private class JournalEditorSlot(
    val dateIso: String,
    val currentId: MutableLongState,
    val hadDbNote: MutableState<Boolean>,
    val localState: MutableState<Note?>,
    val blankNote: MutableState<Note>,
    val pendingWrites: MutableStateFlow<Note?>,
)

/**
 * Binds [dateIso] (`YYYY-MM-DD`) to its live Room row in [notesViewModel], debouncing
 * saves, skipping phantom writes for blank days, and flushing pending edits immediately
 * on dispose or explicit [EditableJournalState.flushNow].
 */
@Composable
fun rememberEditableJournalNote(
    notesViewModel: NotesViewModel,
    dateIso: String,
): EditableJournalState {
    val slot =
        remember(dateIso) {
            JournalEditorSlot(
                dateIso = dateIso,
                currentId = mutableLongStateOf(0L),
                hadDbNote = mutableStateOf(false),
                localState = mutableStateOf(null),
                blankNote = mutableStateOf(blankJournalNote(dateIso)),
                pendingWrites = MutableStateFlow(null),
            )
        }
    val loadedFlow =
        remember(notesViewModel, dateIso) {
            notesViewModel.journalNoteByDateFlow(dateIso).map { it to true }
        }
    val loadedPair by loadedFlow.collectAsStateWithLifecycle(initialValue = null to false)
    val dbNote = loadedPair.first
    val hasLoaded = loadedPair.second

    AdoptJournalDbNoteEffect(slot, dbNote, hasLoaded)
    DebouncedJournalSaveEffect(notesViewModel, slot)

    val flushNow: () -> Unit = {
        val pending = slot.pendingWrites.value
        if (pending != null) {
            slot.pendingWrites.value = null
            notesViewModel.flushPendingOnDispose(pending, slot.currentId.longValue)
        }
    }
    DisposableEffect(dateIso) {
        onDispose { flushNow() }
    }

    return EditableJournalState(
        dateIso = dateIso,
        note = slot.localState.value ?: slot.blankNote.value,
        hasLoaded = hasLoaded,
        setNote = { updated -> writeJournalSlot(slot, updated, dbNote != null) },
        flushNow = flushNow,
        ensurePersisted = { forcePersistJournalSlot(slot) },
    )
}

@Composable
private fun AdoptJournalDbNoteEffect(
    slot: JournalEditorSlot,
    dbNote: Note?,
    hasLoaded: Boolean,
) {
    LaunchedEffect(dbNote, hasLoaded) {
        if (!hasLoaded) return@LaunchedEffect
        if (dbNote != null) {
            slot.hadDbNote.value = true
            slot.currentId.longValue = dbNote.id
            if (slot.localState.value == null || slot.pendingWrites.value == null) {
                slot.localState.value = dbNote
            }
        } else if (slot.hadDbNote.value) {
            // The saved journal row was deleted: reset to a clean blank day with a fresh syncId.
            slot.hadDbNote.value = false
            slot.currentId.longValue = 0L
            slot.pendingWrites.value = null
            slot.localState.value = null
            slot.blankNote.value = blankJournalNote(slot.dateIso)
        }
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun DebouncedJournalSaveEffect(
    notesViewModel: NotesViewModel,
    slot: JournalEditorSlot,
) {
    LaunchedEffect(notesViewModel, slot.dateIso) {
        slot.pendingWrites.filterNotNull().debounce(NotesViewModel.SAVE_DEBOUNCE_MS).collect { newValue ->
            val newId = notesViewModel.persistPendingNote(newValue, slot.currentId.longValue)
            if (newId != null && slot.currentId.longValue == 0L && newId > 0L) {
                slot.currentId.longValue = newId
                if (slot.localState.value?.id == 0L) {
                    slot.localState.value = slot.localState.value?.copy(id = newId)
                }
            }
            if (slot.pendingWrites.value == newValue) slot.pendingWrites.value = null
        }
    }
}

private fun writeJournalSlot(
    slot: JournalEditorSlot,
    updated: Note,
    hasDbRow: Boolean,
) {
    val tagged = updated.copy(journalDate = slot.dateIso)
    slot.localState.value = tagged
    val existsInDb = slot.currentId.longValue != 0L || hasDbRow
    slot.pendingWrites.value = if (existsInDb || tagged.hasJournalContent()) tagged else null
}

private fun forcePersistJournalSlot(slot: JournalEditorSlot) {
    val tagged = (slot.localState.value ?: slot.blankNote.value).copy(journalDate = slot.dateIso)
    slot.localState.value = tagged
    slot.pendingWrites.value = tagged
}

private fun blankJournalNote(dateIso: String): Note =
    Note(
        id = 0L,
        title = "",
        content = "",
        journalDate = dateIso,
    )
