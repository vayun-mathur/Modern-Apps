package com.vayunmathur.email.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.email.R
import com.vayunmathur.email.data.UnsubscribeMethod
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Stateless unsubscribe confirmation shown by the UnsubscribeDialog route. */
@Composable
fun UnsubscribeDialogContent(
    method: UnsubscribeMethod,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val (message, confirmLabel) = when (method) {
        is UnsubscribeMethod.OneClickPost -> "Send an unsubscribe request to the sender?" to "Unsubscribe"
        is UnsubscribeMethod.OpenWeb -> "Open the unsubscribe page in your browser?" to "Open"
        is UnsubscribeMethod.SendMail -> "Compose an unsubscribe email to ${method.address}?" to "Compose"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.unsubscribe)) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(com.vayunmathur.library.ui.R.string.cancel)) }
        },
    )
}
