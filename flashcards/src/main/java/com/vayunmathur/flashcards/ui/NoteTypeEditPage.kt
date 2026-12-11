package com.vayunmathur.flashcards.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.data.NoteTypeKind
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.platform.deleteNoteTypeImpl
import com.vayunmathur.flashcards.platform.saveNoteTypeImpl
import com.vayunmathur.library.util.NavBackStack

/** Binds the editor for the note type with [noteTypeId] (0 for a new one). */
@Composable
fun NoteTypeEditPage(backStack: NavBackStack<Route>, viewModel: FlashcardsViewModel, noteTypeId: Long) {
    val noteTypes by viewModel.noteTypes.collectAsStateWithLifecycle()
    val cfg = noteTypes.firstOrNull { it.noteType.id == noteTypeId }
    val isNew = noteTypeId == 0L

    val actions = remember(backStack, viewModel, noteTypeId) {
        object : NoteTypeEditActions {
            override fun back() { backStack.pop() }
            override fun save(name: String, css: String, type: Int, fields: List<String>, templates: List<TemplateDraft>) {
                viewModel.saveNoteTypeImpl(noteTypeId, name, css, type, fields, templates)
                backStack.pop()
            }
            override fun delete() {
                viewModel.deleteNoteTypeImpl(noteTypeId)
                backStack.pop()
            }
        }
    }

    key(noteTypeId) {
        NoteTypeEditScreen(
            state = NoteTypeEditUiState(
                id = noteTypeId,
                name = cfg?.noteType?.name.orEmpty(),
                css = cfg?.noteType?.css.orEmpty(),
                type = cfg?.noteType?.type ?: NoteTypeKind.STANDARD,
                fields = cfg?.fields?.map { it.name } ?: listOf("Front", "Back"),
                templates = cfg?.templates?.map { TemplateDraft(it.name, it.qfmt, it.afmt) }
                    ?: listOf(TemplateDraft("Card 1", "{{Front}}", "{{FrontSide}}\n\n---\n\n{{Back}}")),
                isNew = isNew,
            ),
            actions = actions,
        )
    }
}
