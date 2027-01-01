package com.vayunmathur.notes.ui

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.domain.tagKey
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.ui.dialogs.DeleteNoteDialogPage
import com.vayunmathur.notes.ui.dialogs.DeleteTagDialog
import com.vayunmathur.notes.ui.dialogs.JournalDatePickerDialogPage
import com.vayunmathur.notes.ui.dialogs.RenameTagDialog

/** Registers every destination entry for the notes navigation graph. */
fun EntryProviderScope<Route>.registerNotesEntries(
    backStack: NavBackStack<Route>,
    notesViewModel: NotesViewModel,
) {
    entry<Route.Loading>(metadata = LoadingPage()) {
        val searchQuery by notesViewModel.searchQuery.collectAsStateWithLifecycle()
        NotesLoadingScreen(
            searchQuery = searchQuery,
            onSearchQueryChange = notesViewModel::setSearchQuery,
            onCreateNote = { backStack.pushOrReplace(Route.Note(0)) },
        )
    }
    entry<Route.NotesList>(
        metadata =
            ListPage(
                detailPlaceholder = {
                    NoteDetailPlaceholder(onCreateNote = { backStack.pushOrReplace(Route.Note(0)) })
                },
            ) + SiblingPage(),
    ) { NotesListPage(backStack, notesViewModel) }
    entry<Route.Journal>(metadata = SiblingPage()) { JournalPage(backStack, notesViewModel) }
    entry<Route.Note>(metadata = ListDetailPage() + MorphPage()) {
        NotePage(backStack, notesViewModel, it.id)
    }
    entry<Route.ExternalNote>(metadata = ListDetailPage()) {
        ExternalNoteScreen(backStack, notesViewModel, it.uri)
    }
    entry<Route.InkEditor>(metadata = FullscreenPage()) {
        InkEditorPage(backStack, notesViewModel, it.noteId, it.blockId)
    }
    entry<Route.RenameTagDialog>(metadata = DialogPage()) { route ->
        val tags by notesViewModel.tagCounts.collectAsStateWithLifecycle()
        RenameTagDialog(
            tag = route.tag,
            existingTags = tags.map { it.name },
            onRename = { to -> notesViewModel.renameTag(route.tag, to) },
            onDismiss = backStack::pop,
        )
    }
    entry<Route.DeleteTagDialog>(metadata = DialogPage()) { route ->
        val tags by notesViewModel.tagCounts.collectAsStateWithLifecycle()
        val count = tags.firstOrNull { tagKey(it.name) == tagKey(route.tag) }?.count ?: 0
        DeleteTagDialog(
            tag = route.tag,
            count = count,
            onConfirm = { notesViewModel.deleteTag(route.tag) },
            onDismiss = backStack::pop,
        )
    }
    entry<Route.DeleteNoteDialog>(metadata = DialogPage()) {
        DeleteNoteDialogPage(backStack, notesViewModel, it)
    }
    entry<Route.JournalDatePickerDialog>(metadata = DialogPage()) {
        JournalDatePickerDialogPage(backStack, notesViewModel, it)
    }
}
