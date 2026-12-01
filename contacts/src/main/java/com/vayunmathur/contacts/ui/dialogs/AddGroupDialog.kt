package com.vayunmathur.contacts.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.contacts.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.library.ui.R as UiR

/**
 * The add-group dialog content for `Route.AddGroupDialog`, stateless apart
 * from the group-name field (dialog-local input, like a rename field):
 * the route entry owns creating the group and popping the dialog.
 */
@Composable
fun AddGroupDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var newGroupName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_group)) },
        text = {
            TextField(
                value = newGroupName,
                onValueChange = { newGroupName = it },
                placeholder = { Text(stringResource(R.string.enter_group_name)) },
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (newGroupName.isNotBlank()) onConfirm(newGroupName) },
            ) {
                Text(stringResource(UiR.string.add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}
