package com.vayunmathur.notes.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.notes.R

/**
 * The delete-note confirmation for `Route.DeleteNoteDialog`, stateless for
 * previews/tests. Notes have no trash or recycle bin, so confirming permanently
 * deletes the selected note(s).
 */
@Composable
fun DeleteNoteDialog(
    count: Int,
    noteTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val safeCount = count.coerceAtLeast(1)
    val message =
        if (safeCount == 1 && noteTitle.isNotBlank()) {
            stringResource(R.string.delete_note_named_message, noteTitle)
        } else {
            pluralStringResource(R.plurals.delete_note_message, safeCount, safeCount)
        }
    ConfirmDialog(
        title = pluralStringResource(R.plurals.delete_note_title, safeCount, safeCount),
        message = message,
        confirmLabel = stringResource(R.string.delete),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
