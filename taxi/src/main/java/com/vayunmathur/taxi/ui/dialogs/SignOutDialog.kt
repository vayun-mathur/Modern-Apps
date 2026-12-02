package com.vayunmathur.taxi.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.taxi.R

/**
 * Stateless sign-out confirmation for `Route.SignOutDialog`: the route
 * entry owns the provider sign-out, the busy state and popping itself.
 */
@Composable
fun SignOutDialog(
    signingOut: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!signingOut) onDismiss() },
        title = { Text(stringResource(R.string.sign_out_title)) },
        text = { Text(stringResource(R.string.sign_out_message)) },
        confirmButton = {
            TextButton(enabled = !signingOut, onClick = onConfirm) {
                Text(stringResource(R.string.sign_out), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(enabled = !signingOut, onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}
