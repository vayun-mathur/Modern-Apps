package com.vayunmathur.fooddelivery.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * Single-establishment cart confirmation: UCP checkout sessions scope to one establishment,
 * so adding from [newName] clears the existing cart from [currentName].
 */
@Composable
fun PendingCartDialog(
    currentName: String,
    newName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val bodyText =
        if (currentName.isNotBlank() && newName.isNotBlank()) {
            stringResource(R.string.start_new_cart_body, newName, currentName)
        } else {
            stringResource(R.string.start_new_cart_body_generic)
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.start_new_cart_title)) },
        text = { Text(bodyText) },
        confirmButton = {
            Button(onClick = onConfirm) { Text(stringResource(R.string.start_new_cart_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.keep_cart)) }
        },
    )
}
