package com.vayunmathur.code.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ConfirmDialog

/** Confirmation for closing the dirty tab at the route's index. */
@Composable
fun DiscardTabDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.discard_changes_title),
        confirmLabel = stringResource(R.string.discard),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
