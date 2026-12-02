package com.vayunmathur.securemail.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.securemail.R

/**
 * The permanent-delete confirmation for `Route.DeleteForeverDialog`,
 * stateless: the count and the empty-trash shape are passed in and the route
 * entry owns deleting and popping the dialog.
 */
@Composable
fun DeleteForeverDialog(
    messageCount: Int,
    emptyTrash: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (emptyTrash) {
                    stringResource(R.string.inbox_empty_trash_title)
                } else {
                    stringResource(R.string.inbox_delete_forever_title)
                },
            )
        },
        text = {
            Text(pluralStringResource(R.plurals.inbox_permanent_delete_message, messageCount, messageCount))
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(UiR.string.delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
    )
}
