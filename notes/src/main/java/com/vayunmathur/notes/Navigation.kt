package com.vayunmathur.notes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.notes.domain.tagKey
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.ui.ExternalNoteScreen
import com.vayunmathur.notes.ui.InkEditorPage
import com.vayunmathur.notes.ui.NoteDetailPlaceholder
import com.vayunmathur.notes.ui.NotePage
import com.vayunmathur.notes.ui.NotesListPage
import com.vayunmathur.notes.ui.NotesLoadingScreen
import com.vayunmathur.notes.ui.dialogs.DeleteNoteDialogPage
import com.vayunmathur.notes.ui.dialogs.DeleteTagDialog
import com.vayunmathur.notes.ui.dialogs.RenameTagDialog

@Composable
fun Navigation(notesViewModel: NotesViewModel) {
    val hasLoaded by notesViewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(Route.Loading, hasLoaded, { Route.NotesList })
    val externalOpens by notesViewModel.externalOpens.collectAsStateWithLifecycle()
    val noteOpens by notesViewModel.noteOpens.collectAsStateWithLifecycle()
    LaunchedEffect(externalOpens, noteOpens) {
        externalOpens.firstOrNull()?.let { uri ->
            notesViewModel.consumeExternal(uri)
            backStack.add(Route.ExternalNote(uri))
        }
        noteOpens.firstOrNull()?.let { noteId ->
            notesViewModel.consumeNoteOpen(noteId)
            backStack.pushOrReplace(Route.Note(noteId))
        }
    }
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            val searchQuery by notesViewModel.searchQuery.collectAsStateWithLifecycle()
            NotesLoadingScreen(
                searchQuery = searchQuery,
                onSearchQueryChange = notesViewModel::setSearchQuery,
                onCreateNote = { backStack.pushOrReplace(Route.Note(0)) },
            )
        }
        entry<Route.NotesList>(
            metadata = ListPage(
                detailPlaceholder = {
                    NoteDetailPlaceholder(onCreateNote = { backStack.pushOrReplace(Route.Note(0)) })
                },
            ),
        ) { NotesListPage(backStack, notesViewModel) }
        entry<Route.Note>(metadata = ListDetailPage() + MorphPage()) { NotePage(backStack, notesViewModel, it.id) }
        entry<Route.ExternalNote>(metadata = ListDetailPage()) { ExternalNoteScreen(backStack, notesViewModel, it.uri) }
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
    }
}
