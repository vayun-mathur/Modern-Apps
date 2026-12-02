package com.vayunmathur.taxi.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.taxi.R

/**
 * Stateless cancel-outcome message for `Route.CancelResultDialog`.
 * [outcome] is `done`, `failed` or `unsupported`, as carried by the route.
 */
@Composable
fun CancelResultDialog(
    outcome: String,
    message: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (outcome) {
                    "done" -> stringResource(R.string.ride_cancelled)
                    "failed" -> stringResource(R.string.cancel_failed, message)
                    else -> stringResource(R.string.cancel_failed, "unsupported")
                },
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.close)) }
        },
    )
}
