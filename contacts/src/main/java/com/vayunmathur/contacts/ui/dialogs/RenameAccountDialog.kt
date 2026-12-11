package com.vayunmathur.contacts.ui.dialogs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.renameLocalAccount
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.AppMessages

@Composable
fun RenameAccountDialog(
    viewModel: ContactViewModel,
    target: ContactAccount,
    onDismiss: () -> Unit,
) {
    val accountNameExistsMessage = stringResource(R.string.account_name_exists)
    var newName by rememberSaveable(target.name, target.type) { mutableStateOf(target.name) }
    val trimmedName = newName.trim()
    val submit = {
        if (trimmedName.isNotEmpty()) {
            viewModel.renameLocalAccount(target, trimmedName) { ok, err ->
                if (!ok && err == "collision") {
                    AppMessages.show(accountNameExistsMessage)
                }
            }
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 560.dp),
        title = { Text(stringResource(R.string.rename_account)) },
        text = {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                label = { Text(stringResource(R.string.account_name)) },
            )
        },
        confirmButton = {
            TextButton(
                enabled = trimmedName.isNotEmpty(),
                onClick = submit,
            ) { Text(stringResource(UiR.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}
