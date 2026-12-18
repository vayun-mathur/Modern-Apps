package com.vayunmathur.remote.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.remote.R

/** Confirmation dialog route for forgetting a paired Google TV. */
@Composable
fun ForgetDeviceDialog(
    tvName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.forget_dialog_title, tvName)) },
        text = { Text(stringResource(R.string.forget_dialog_body)) },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(stringResource(R.string.forget_action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
