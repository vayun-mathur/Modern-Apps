package com.vayunmathur.wallet.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.IdentityDocument
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.ui.IdentityTypeLabels

/** Delete confirmation dialog route (`Route.DeleteIdentityDocument`) for an identity document. */
@Composable
fun DeleteIdentityDialog(
    document: IdentityDocument?,
    onConfirm: (IdentityDocument) -> Unit,
    onDismiss: () -> Unit,
) {
    val current = document ?: return
    val typeLabel = stringResource(IdentityTypeLabels.documentTypeRes(IdentityDocumentType.fromStorage(current.type)))
    val displayName = current.title.ifBlank { typeLabel }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.identity_delete_title)) },
        text = { Text(stringResource(R.string.identity_delete_body, displayName)) },
        confirmButton = {
            TextButton(onClick = { onConfirm(current) }) { Text(stringResource(R.string.pass_delete_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.pass_cancel)) }
        },
    )
}
