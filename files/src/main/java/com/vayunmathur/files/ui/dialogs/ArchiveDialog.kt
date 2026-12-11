package com.vayunmathur.files.ui.dialogs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.vayunmathur.files.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.library.ui.R as UiR

/**
 * Archive-name dialog for `Route.ArchiveDialog`, stateless apart from the
 * name field itself: the initial name travels in the route, confirming
 * reports the entered name and dismissing reports nothing.
 */
@Composable
fun ArchiveDialog(
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var archiveName by rememberSaveable(initialName) { mutableStateOf(initialName) }
    val trimmed = archiveName.trim()
    val canConfirm = trimmed.isNotEmpty()
    val confirm = { if (canConfirm) onConfirm(trimmed) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.archive_selection)) },
        text = {
            TextField(
                value = archiveName,
                onValueChange = { archiveName = it },
                label = { Text(stringResource(R.string.zip_file_name_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { confirm() }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = confirm, enabled = canConfirm) {
                Text(stringResource(R.string.archive))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
    )
}
