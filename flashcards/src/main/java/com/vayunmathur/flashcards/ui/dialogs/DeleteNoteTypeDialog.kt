package com.vayunmathur.flashcards.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR

/**
 * The delete-note-type confirmation for `Route.DeleteNoteTypeDialog`,
 * stateless: the route entry owns deleting the note type and popping.
 */
@Composable
fun DeleteNoteTypeDialog(name: String, noteCount: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(UiR.string.delete),
        message = pluralStringResource(R.plurals.delete_note_type_message, noteCount, name, noteCount),
        confirmLabel = stringResource(UiR.string.delete),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
