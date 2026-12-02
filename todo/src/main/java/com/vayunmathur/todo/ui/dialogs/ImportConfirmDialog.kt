package com.vayunmathur.todo.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.todo.R
import com.vayunmathur.todo.domain.format.ImportedTask
import com.vayunmathur.library.ui.R as UiR

/** Import preview for `Route.ImportConfirmDialog`; the parsed tasks live in the ViewModel. */
@Composable
fun ImportConfirmDialog(tasks: List<ImportedTask>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.import_confirm, tasks.size, tasks.size)) },
        text = {
            Text(
                tasks.take(PREVIEW).joinToString("\n") { "• " + it.title } +
                    if (tasks.size > PREVIEW) "\n…" else "",
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.import_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}

private const val PREVIEW = 8
