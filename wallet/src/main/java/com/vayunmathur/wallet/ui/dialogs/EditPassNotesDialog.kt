package com.vayunmathur.wallet.ui.dialogs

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
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass

/** Dialog route (`Route.EditPassNotes`) to edit personal notes attached to any pass or card. */
@Composable
fun EditPassNotesDialog(
    pass: Pass?,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val current = pass ?: return
    var notes by rememberSaveable(current.id) { mutableStateOf(current.notes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pass_notes_title)) },
        text = {
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                placeholder = { Text(stringResource(R.string.pass_notes_placeholder)) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(notes) }) { Text(stringResource(R.string.wallet_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.pass_cancel)) }
        },
    )
}
