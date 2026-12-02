package com.vayunmathur.files.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.files.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * Notification-permission rationale for `Route.EnableNotificationsDialog`,
 * stateless: confirming asks the host to launch the permission request,
 * dismissing reports the skip. Either way the host marks the prompt shown.
 */
@Composable
fun EnableNotificationsDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.enable_notifications)) },
        text = { Text(stringResource(R.string.notification_permission_rationale)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.enable)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.skip)) }
        },
    )
}
