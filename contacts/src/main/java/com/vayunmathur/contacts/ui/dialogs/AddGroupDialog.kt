package com.vayunmathur.contacts.ui.dialogs

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.contacts.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.TextInputDialog

/**
 * The add-group dialog content for `Route.AddGroupDialog`, stateless apart
 * from the group-name field (dialog-local input, like a rename field):
 * the route entry owns creating the group and popping the dialog.
 */
@Composable
fun AddGroupDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    TextInputDialog(
        title = stringResource(R.string.add_group),
        label = stringResource(R.string.group_name),
        placeholder = stringResource(R.string.enter_group_name),
        confirmLabel = stringResource(UiR.string.add),
        dismissLabel = stringResource(UiR.string.cancel),
        modifier = Modifier.widthIn(max = 560.dp),
        confirmEnabled = { it.trim().isNotEmpty() },
        onConfirm = { onConfirm(it.trim()) },
        onDismiss = onDismiss,
    )
}
