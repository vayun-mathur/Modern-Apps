package com.vayunmathur.recorder.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.recorder.R

/** Delete confirmation content for the delete route; confirming also removes the audio file. */
@Composable
fun DeleteRecordingDialog(
    title: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.delete_recording),
        confirmLabel = stringResource(R.string.delete),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        message = stringResource(R.string.delete_recording_message, title),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
    )
}
