package com.vayunmathur.notes.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.notes.R

/**
 * The delete-tag confirmation for `Route.DeleteTagDialog`, stateless for
 * previews/tests. Deleting a tag strips it from every note; it never
 * deletes a note.
 */
@Composable
fun DeleteTagDialog(tag: String, count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.delete_tag_title, tag),
        message = pluralStringResource(R.plurals.delete_tag_message, count, count),
        confirmLabel = stringResource(UiR.string.delete),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
