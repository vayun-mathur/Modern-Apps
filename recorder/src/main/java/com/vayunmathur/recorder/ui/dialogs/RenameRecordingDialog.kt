package com.vayunmathur.recorder.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.TextInputDialog
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.sanitiseTitle

/** Rename dialog content for the rename route: one title field, blank rejected. */
@Composable
fun RenameRecordingDialog(
    currentTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.rename_recording),
        confirmLabel = stringResource(R.string.save),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        initialValue = currentTitle,
        label = stringResource(R.string.recording_title),
        dismissLabel = stringResource(R.string.cancel),
        confirmEnabled = { sanitiseTitle(it) != null },
    )
}
