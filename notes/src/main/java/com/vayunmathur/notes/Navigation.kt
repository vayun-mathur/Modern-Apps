package com.vayunmathur.notes

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.IconBook
import com.vayunmathur.library.ui.IconNote
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.ui.registerNotesEntries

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

    // Notes is the home tab: system Back from Journal returns to Notes rather than exiting.
    val currentRoute = backStack.backStack.lastOrNull()
    BackHandler(enabled = currentRoute is Route.Journal) {
        backStack.reset(Route.NotesList)
    }

    val tabs =
        listOf<RouteTab<Route>>(
            RouteTab(Route.NotesList, stringResource(R.string.tab_notes)) { IconNote() },
            RouteTab(Route.Journal, stringResource(R.string.tab_journal)) {
                IconBook(contentDescription = null)
            },
        )

    TabbedPagerScaffold(
        backStack = backStack,
        tabs = tabs,
        loadingRoute = Route.Loading,
        loadingTabRoute = Route.NotesList,
    ) {
        MainNavigation(backStack) {
            registerNotesEntries(backStack, notesViewModel)
        }
    }
}
