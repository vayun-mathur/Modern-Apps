package com.vayunmathur.vpn.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.vpn.R

/**
 * The delete-all-logs confirmation for `Route.DeleteAllLogsDialog`, stateless:
 * the route entry owns deleting the logs and popping the dialog.
 */
@Composable
fun DeleteAllLogsDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_all_logs)) },
        text = { Text(stringResource(R.string.this_will_permanently_remove_all_connect)) },
        confirmButton = {
            Button(onClick = onConfirm) { Text(stringResource(UiR.string.delete)) }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
    )
}
