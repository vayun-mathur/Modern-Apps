package com.vayunmathur.notes.ui.dialogs

import androidx.compose.runtime.Composable
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.platform.NotesViewModel

/**
 * Binds `Route.DeleteNoteDialog` to the stateless [DeleteNoteDialog], deleting
 * the targeted note(s) and popping any open editor for a deleted note only on
 * explicit confirmation.
 */
@Composable
fun DeleteNoteDialogPage(
    backStack: NavBackStack<Route>,
    notesViewModel: NotesViewModel,
    route: Route.DeleteNoteDialog,
) {
    val count = maxOf(route.noteIds.size, route.syncIds.size, 1)
    DeleteNoteDialog(
        count = count,
        noteTitle = route.noteTitle,
        onConfirm = {
            notesViewModel.deleteNotes(route.noteIds, route.syncIds)
            val top = backStack.backStack.lastOrNull()
            if (top is Route.Note && (route.popNoteRoute || top.id in route.noteIds)) {
                backStack.pop()
            }
        },
        onDismiss = backStack::pop,
    )
}
