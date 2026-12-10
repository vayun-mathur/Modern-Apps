package com.vayunmathur.office.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.office.R

/** Stateless delete/remove confirmation for one online document. */
@Composable
fun DeleteOnlineDocumentDialogContent(
    title: String,
    owner: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (owner) R.string.delete_document else UiR.string.remove)) },
        text = {
            Text(
                stringResource(
                    if (owner) R.string.delete_document_message
                    else R.string.remove_document_message,
                    title,
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(if (owner) R.string.delete_document else UiR.string.remove))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}
