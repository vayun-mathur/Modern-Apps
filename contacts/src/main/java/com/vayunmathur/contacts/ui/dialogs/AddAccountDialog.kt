package com.vayunmathur.contacts.ui.dialogs

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.createAccount
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.TextInputDialog

@Composable
fun AddAccountDialog(
    viewModel: ContactViewModel,
    onDismiss: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.add_contacts_account),
        label = stringResource(R.string.account_name),
        confirmLabel = stringResource(UiR.string.add),
        dismissLabel = stringResource(UiR.string.cancel),
        modifier = Modifier.widthIn(max = 560.dp),
        confirmEnabled = { it.trim().isNotEmpty() },
        onConfirm = { name -> viewModel.createAccount(name.trim()) },
        onDismiss = onDismiss,
    )
}
