package com.vayunmathur.taxi.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
        title = when (outcome) {
            "done" -> { { Text(stringResource(R.string.ride_cancelled)) } }
            "failed" -> null
            else -> { { Text(stringResource(R.string.cancel_unsupported)) } }
        },
        text = if (outcome == "failed") {
            {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.cancel_failed, message))
                }
            }
        } else {
            null
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.close)) }
        },
    )
}
