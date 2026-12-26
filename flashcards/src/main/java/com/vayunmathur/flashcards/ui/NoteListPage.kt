package com.vayunmathur.flashcards.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.flashcards.R
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.data.Note
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.platform.cardsForImpl
import com.vayunmathur.flashcards.platform.deleteNoteImpl
import com.vayunmathur.flashcards.platform.deleteNotesImpl
import com.vayunmathur.flashcards.platform.exportApkgImpl
import com.vayunmathur.flashcards.platform.exportCsvImpl
import com.vayunmathur.flashcards.platform.importFileImpl
import com.vayunmathur.flashcards.platform.notesForImpl
import com.vayunmathur.flashcards.platform.reorderNotesImpl
import com.vayunmathur.flashcards.platform.setNotesSuspendedImpl
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.flow.map

/** Binds the deck with [deckId] to the stateless [NoteListScreen]. */
@Composable
fun NoteListPage(
    backStack: NavBackStack<Route>,
    viewModel: FlashcardsViewModel,
    deckId: Long,
) {
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.share_deck)
    val decks by viewModel.decks.collectAsStateWithLifecycle()
    // Derive per-deck load completion directly from this deck's flow: NoteListPage does not
    // collect viewModel.notes (WhileSubscribed), so viewModel.hasLoadedNotes would stay false
    // and leave an empty deck stuck on the loading state forever.
    val notesState by remember(deckId) {
        viewModel.notesForImpl(deckId).map<List<Note>, List<Note>?> { it }
    }.collectAsStateWithLifecycle(initialValue = null)
    val hasLoaded = notesState != null
    val notes = notesState.orEmpty()
    val cards by remember(deckId) { viewModel.cardsForImpl(deckId) }
        .collectAsStateWithLifecycle(emptyList())

    val deckName = decks.firstOrNull { it.id == deckId }?.name ?: ""
    val now = System.currentTimeMillis()
    val cardsByNote = cards.groupBy { it.noteId }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let { viewModel.importFileImpl(deckId, it) }
    }

    LaunchedEffect(viewModel, deckId) {
        viewModel.shareRequests.collect { uri ->
            val mimeType = if (uri.lastPathSegment?.endsWith(".csv", ignoreCase = true) == true) {
                "text/csv"
            } else {
                // Real Anki package type (the exported file is a .apkg), so
                // receivers such as AnkiDroid route it instead of generic handlers.
                "application/vnd.anki"
            }
            ExternalIntents.shareFile(
                context = context,
                uri = uri,
                mimeType = mimeType,
                chooserTitle = shareTitle,
            )
        }
    }

    val actions = remember(backStack, viewModel, deckId) {
        object : NoteListActions {
            override fun back() { backStack.pop() }
            override fun openNote(id: Long) {
                val route = Route.NoteEdit(deckId, id)
                // Re-tapping another note replaces the editor instead of stacking
                // NoteEdit on NoteEdit.
                if (backStack.last() is Route.NoteEdit) backStack.setLast(route) else backStack.add(route)
            }
            override fun addNote() {
                val route = Route.NoteEdit(deckId, 0)
                if (backStack.last() is Route.NoteEdit) backStack.setLast(route) else backStack.add(route)
            }
            override fun deleteNote(note: Note) { viewModel.deleteNoteImpl(note) }
            override fun study(tags: Set<String>) {
                backStack.add(Route.Review(deckId, tags = tags.toList()))
            }
            override fun openCustomStudyDialog(tags: Set<String>) {
                backStack.add(Route.CustomStudyDialog(deckId, tags.toList()))
            }
            override fun reorder(notes: List<Note>) { viewModel.reorderNotesImpl(notes) }
            override fun openStats() { backStack.add(Route.Stats) }
            override fun share() { viewModel.exportApkgImpl(deckId) }
            override fun exportCsv() { viewModel.exportCsvImpl(deckId) }
            override fun deleteNotes(ids: List<Long>) { viewModel.deleteNotesImpl(ids) }
            override fun openMoveNotesDialog(ids: List<Long>) {
                backStack.add(Route.MoveNotesDialog(deckId, ids))
            }
            override fun openTagDialog(ids: List<Long>, addTag: Boolean) {
                backStack.add(Route.TagDialog(ids, addTag))
            }
            override fun setSuspended(ids: List<Long>, suspended: Boolean) {
                viewModel.setNotesSuspendedImpl(ids, suspended)
            }
            override fun openResetSchedulingDialog(ids: List<Long>) {
                backStack.add(Route.ResetSchedulingDialog(ids))
            }
        }
    }

    val rows = notes.sortedBy { it.position }.map { note ->
        val noteCards = cardsByNote[note.id].orEmpty()
        NoteRow(
            note = note,
            cardCount = noteCards.size,
            suspended = noteCards.isNotEmpty() && noteCards.all { it.isSuspended },
        )
    }
    val allTags = notes
        .flatMap { it.tags.split(" ") }
        .filter { it.isNotBlank() }
        .distinct()
        .sorted()

    NoteListScreen(
        state = NoteListUiState(
            deckName = deckName,
            notes = rows,
            dueCount = cards.count { !it.isSuspended && ((!it.isNew && it.dueDate <= now) || it.isNew) },
            tags = allTags,
            decks = decks.filter { it.id != deckId }.map { DeckOption(it.id, it.name) },
            hasLoaded = hasLoaded,
        ),
        actions = actions,
        deckNameSharedKey = "flashcards-deck-name-$deckId",
        onImport = {
            importLauncher.launch(
                arrayOf(
                    "application/octet-stream",
                    "application/zip",
                    "text/csv",
                    "text/comma-separated-values",
                    "text/plain",
                    "*/*",
                ),
            )
        },
    )
}
