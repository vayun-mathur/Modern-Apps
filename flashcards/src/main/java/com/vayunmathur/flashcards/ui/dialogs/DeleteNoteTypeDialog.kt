package com.vayunmathur.flashcards.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.ConfirmDialog

/**
 * The delete-note-type confirmation for `Route.DeleteNoteTypeDialog`,
 * stateless: the route entry owns deleting the note type and popping.
 */
@Composable
fun DeleteNoteTypeDialog(name: String, noteCount: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.delete),
        message = pluralStringResource(R.plurals.delete_note_type_message, noteCount, name, noteCount),
        confirmLabel = stringResource(R.string.delete),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
