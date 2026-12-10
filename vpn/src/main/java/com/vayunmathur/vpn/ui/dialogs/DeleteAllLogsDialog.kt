package com.vayunmathur.vpn.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.vpn.R

/**
 * The delete-all-logs confirmation for `Route.DeleteAllLogsDialog`, stateless:
 * the route entry owns deleting the logs and popping the dialog.
 */
@Composable
fun DeleteAllLogsDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.delete_all_logs),
        message = stringResource(R.string.this_will_permanently_remove_all_connect),
        confirmLabel = stringResource(UiR.string.delete),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
