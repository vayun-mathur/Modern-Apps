package com.vayunmathur.contacts.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.contacts.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.TextInputDialog

/**
 * The rename-group dialog content for `Route.RenameGroupDialog`, built on the
 * shared [TextInputDialog]: the field starts at [currentName], and confirm is
 * gated on a non-blank trimmed name (the same rule as creating a group). The
 * route entry owns the provider rename and popping the dialog.
 */
@Composable
fun RenameGroupDialog(currentName: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    TextInputDialog(
        title = stringResource(R.string.rename_group),
        initialValue = currentName,
        label = stringResource(R.string.group_name),
        placeholder = stringResource(R.string.enter_group_name),
        confirmLabel = stringResource(UiR.string.rename),
        dismissLabel = stringResource(UiR.string.cancel),
        confirmEnabled = { it.trim().isNotEmpty() },
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
