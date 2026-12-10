
package com.vayunmathur.wallet.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass

/** Delete confirmation (a dialog route) for one stored pass. */
@Composable
fun DeletePassDialog(
    pass: Pass?,
    onConfirm: (Pass) -> Unit,
    onDismiss: () -> Unit,
) {
    val current = pass ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pass_delete_title)) },
        text = {
            Text(stringResource(R.string.pass_delete_body, current.description.ifBlank { current.organizationName }))
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(current) }) { Text(stringResource(R.string.pass_delete_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.pass_cancel)) }
        },
    )
}
