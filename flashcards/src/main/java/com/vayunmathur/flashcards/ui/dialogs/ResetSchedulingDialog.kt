package com.vayunmathur.flashcards.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR

/**
 * The reset-scheduling confirmation for `Route.ResetSchedulingDialog`,
 * stateless: the route entry owns resetting the notes and popping.
 */
@Composable
fun ResetSchedulingDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.reset_scheduling),
        message = stringResource(R.string.reset_scheduling_message),
        confirmLabel = stringResource(R.string.reset_scheduling),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
