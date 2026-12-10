package com.vayunmathur.flashcards.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.data.NoteTypeKind
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.library.util.NavBackStack

/** Binds the note-type manager list. */
@Composable
fun NoteTypeListPage(backStack: NavBackStack<Route>, viewModel: FlashcardsViewModel) {
    val noteTypes by viewModel.noteTypes.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val countByType = notes.groupingBy { it.noteTypeId }.eachCount()

    val actions = remember(backStack, viewModel) {
        object : NoteTypeListActions {
            override fun back() { backStack.pop() }
            override fun openNoteType(id: Long) { backStack.add(Route.NoteTypeEdit(id)) }
            override fun addNoteType() { backStack.add(Route.NoteTypeEdit(0)) }
            override fun openDeleteNoteTypeDialog(id: Long, name: String, noteCount: Int) {
                backStack.add(Route.DeleteNoteTypeDialog(id, name, noteCount))
            }
        }
    }

    NoteTypeListScreen(
        state = NoteTypeListUiState(
            noteTypes = noteTypes.map { cfg ->
                NoteTypeSummary(
                    id = cfg.noteType.id,
                    name = cfg.noteType.name,
                    fieldCount = cfg.fields.size,
                    templateCount = cfg.templates.size,
                    noteCount = countByType[cfg.noteType.id] ?: 0,
                    isCloze = cfg.noteType.type == NoteTypeKind.CLOZE,
                )
            },
        ),
        actions = actions,
    )
}
