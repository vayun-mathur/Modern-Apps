package com.vayunmathur.musichoarder.ui.dialogs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.musichoarder.R

/** Dialog for pasting one or more YouTube / YouTube Music song, album, playlist, or artist URLs. */
@Composable
fun PasteUrlDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.paste_url_title)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 6,
                label = { Text(stringResource(R.string.paste_url_label)) },
                placeholder = { Text(stringResource(R.string.paste_url_placeholder)) },
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val value = input.trim()
                    onDismiss()
                    if (value.isNotEmpty()) onConfirm(value)
                },
                enabled = input.isNotBlank(),
            ) {
                Text(stringResource(R.string.paste_url_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
