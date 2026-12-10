package com.vayunmathur.launcher.ui.dialogs

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.ConfirmDialog

/** Stateless uninstall confirmation for the item named [label]. */
@Composable
fun UninstallDialogContent(
    label: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = "Uninstall ${label.ifBlank { "Item" }}?",
        message = "Remove this app and its data.",
        confirmLabel = "Uninstall",
        dismissLabel = "Cancel",
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
