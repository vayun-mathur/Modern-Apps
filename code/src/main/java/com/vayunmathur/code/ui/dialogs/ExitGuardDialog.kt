package com.vayunmathur.code.ui.dialogs

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Exit guard shown on Back with unsaved changes: save all and exit, discard and exit, or stay. */
@Composable
fun ExitGuardDialog(onSaveAllAndExit: () -> Unit, onDiscardAndExit: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.exit_unsaved_title)) },
        text = { Text(stringResource(R.string.exit_unsaved_message)) },
        confirmButton = {
            Row {
                TextButton(onClick = onDiscardAndExit) {
                    Text(stringResource(R.string.discard))
                }
                TextButton(onClick = onSaveAllAndExit) {
                    Text(stringResource(R.string.save_all))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}
