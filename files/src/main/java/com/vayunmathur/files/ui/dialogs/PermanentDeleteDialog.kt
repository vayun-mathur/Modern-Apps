package com.vayunmathur.files.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.files.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

/**
 * Permanent-delete confirmation for `Route.PermanentDeleteDialog`,
 * stateless: the item count travels in the route, confirming reports the
 * choice and dismissing reports nothing. Covers items the system trash
 * cannot take (folders, unindexed files), shared by the directory and
 * trash flows.
 */
@Composable
fun PermanentDeleteDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.delete_permanently_title, count, count)) },
        text = { Text(stringResource(R.string.delete_permanently_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(UiR.string.delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
    )
}
