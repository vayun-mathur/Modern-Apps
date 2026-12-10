package com.vayunmathur.todo.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tasks.take(PREVIEW).forEach { task ->
                    Text("• " + task.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (tasks.size > PREVIEW) Text("…")
            }
        },
        confirmButton = {
            TextButton(enabled = tasks.isNotEmpty(), onClick = onConfirm) { Text(stringResource(R.string.import_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}

private const val PREVIEW = 8
