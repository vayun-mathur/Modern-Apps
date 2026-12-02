package com.vayunmathur.photos.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.photos.R

/** Save dialog for the video editor: save a copy or overwrite the original. */
@Composable
fun SaveDialog(
    onDismiss: () -> Unit,
    onSaveCopy: () -> Unit,
    onOverwrite: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_save)) },
        text = { Text(stringResource(R.string.video_save_prompt)) },
        confirmButton = {
            TextButton(onClick = onSaveCopy) { Text(stringResource(R.string.action_save_as_copy)) }
        },
        dismissButton = {
            TextButton(onClick = onOverwrite) { Text(stringResource(R.string.video_overwrite)) }
        },
    )
}
