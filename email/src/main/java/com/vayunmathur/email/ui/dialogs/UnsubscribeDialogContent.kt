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
        is UnsubscribeMethod.OneClickPost ->
            stringResource(R.string.unsubscribe_confirm_post) to stringResource(R.string.unsubscribe)
        is UnsubscribeMethod.OpenWeb ->
            stringResource(R.string.unsubscribe_confirm_web) to stringResource(R.string.open)
        is UnsubscribeMethod.SendMail ->
            stringResource(R.string.unsubscribe_confirm_mail, method.address) to stringResource(R.string.compose)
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
