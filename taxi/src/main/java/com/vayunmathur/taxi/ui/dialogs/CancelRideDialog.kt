package com.vayunmathur.taxi.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.taxi.R

/**
 * Stateless cancel confirmation for `Route.CancelRideDialog`: the route
 * entry owns the provider cancel call and the result dialog that follows.
 */
@Composable
fun CancelRideDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    cancelling: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = { if (!cancelling) onDismiss() },
        title = { Text(stringResource(R.string.cancel_ride_title)) },
        text = { Text(stringResource(R.string.cancel_ride_message)) },
        confirmButton = {
            TextButton(enabled = !cancelling, onClick = onConfirm) {
                Text(
                    stringResource(if (cancelling) R.string.cancelling else R.string.cancel_ride),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !cancelling, onClick = onDismiss) {
                Text(stringResource(R.string.keep_ride))
            }
        },
    )
}
