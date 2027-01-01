package com.vayunmathur.musichoarder.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.musichoarder.R

/** Confirmation dialog clearing completed entries from MusicHoarder history (leaving files intact). */
@Composable
fun ClearCompletedDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.clear_completed_title),
        message = stringResource(R.string.clear_completed_message),
        confirmLabel = stringResource(R.string.clear),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
