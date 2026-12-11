package com.vayunmathur.things.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.things.R
import com.vayunmathur.library.ui.R as UiR

/** Scale-reset confirmation for `Route.ResetScaleConfirmDialog`, stateless for previews/tests. */
@Composable
fun ResetScaleConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.scale_reset_title),
        message = stringResource(R.string.scale_reset_message),
        confirmLabel = stringResource(UiR.string.reset),
        // Without an explicit dismiss label the dialog renders no cancel button, which is a
        // poor way to guard something destructive.
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
