package com.vayunmathur.games.hub.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.hub.R
import com.vayunmathur.library.ui.ConfirmDialog

/** Destructive confirmation dialog route for deleting a saved Yuu from the plaza. */
@Composable
fun YuuDeleteDialog(
    yuuName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.yuu_delete_title),
        message = stringResource(R.string.yuu_delete_message, yuuName),
        confirmLabel = stringResource(R.string.delete),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
