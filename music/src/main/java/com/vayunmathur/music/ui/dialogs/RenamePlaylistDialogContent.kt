package com.vayunmathur.music.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.music.R

/** Rename editor for a playlist, starting from [initialName]. The text is dialog-local state. */
@Composable
fun RenamePlaylistDialogContent(
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var newName by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_rename_playlist)) },
        text = {
            TextField(value = newName, onValueChange = { newName = it })
        },
        confirmButton = {
            TextButton(
                enabled = newName.isNotBlank(),
                onClick = { onConfirm(newName.trim()) },
            ) {
                Text(stringResource(UiR.string.rename))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}
