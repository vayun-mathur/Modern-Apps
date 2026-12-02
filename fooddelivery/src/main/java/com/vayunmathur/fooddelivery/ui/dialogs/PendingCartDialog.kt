package com.vayunmathur.fooddelivery.ui.dialogs

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * Stateless "start a new cart?" confirmation: ordering is from one restaurant
 * at a time, so confirming clears the cart from [currentName] for [newName].
 */
@Composable
fun PendingCartDialog(
    currentName: String,
    newName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start a new cart?") },
        text = {
            Text(
                "Your cart has items from $currentName. Ordering is from one " +
                    "restaurant at a time, so adding from $newName will clear it."
            )
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text("Start new cart") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Keep my cart") }
        },
    )
}
