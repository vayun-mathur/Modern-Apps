package com.vayunmathur.contacts.ui.dialogs
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.deleteLocalAccount
import com.vayunmathur.library.ui.ConfirmDialog

@Composable
fun DeleteAccountDialog(
    viewModel: ContactViewModel,
    target: ContactAccount,
    onDismiss: () -> Unit
) {
    ConfirmDialog(
        title = stringResource(R.string.delete_account),
        message = stringResource(R.string.delete_local_account_confirm),
        confirmLabel = stringResource(R.string.delete),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = {
            // ConfirmDialog invokes onDismiss() before onConfirm(); do not pop twice.
            viewModel.deleteLocalAccount(target)
        },
        onDismiss = onDismiss
    )
}
