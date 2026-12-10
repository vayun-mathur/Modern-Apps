package com.vayunmathur.contacts.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

@Composable
fun EventDeleteConfirmDialog(
    contactId: Long,
    contactName: String? = null,
    viewModel: ContactViewModel,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 560.dp),
        title = { Text(text = stringResource(R.string.delete_contact_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = if (contactName.isNullOrBlank()) {
                        stringResource(R.string.delete_contact_confirm)
                    } else {
                        stringResource(R.string.delete_contact_name_confirm, contactName)
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // Dispatch directly on viewModelScope inside deleteContact rather than the
                // dialog's composition scope, which onConfirm() cancels immediately on pop.
                viewModel.getContact(contactId)?.let { contact ->
                    viewModel.deleteContact(contact)
                }
                onConfirm()
            }) {
                Text(
                    text = stringResource(UiR.string.delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}
