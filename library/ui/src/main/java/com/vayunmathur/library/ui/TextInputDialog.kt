package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics

/**
 * The name-something dialog: a title, one text field, and confirm/dismiss
 * buttons.
 *
 * The field's text is dialog-local state seeded from [initialValue]; the
 * caller only sees the confirmed value through [onConfirm] (which is called
 * after dismissal, matching [ConfirmDialog]). Gate the confirm button with
 * [confirmEnabled] for the usual not-blank rule instead of letting every
 * caller re-implement it. For a yes/no question use [ConfirmDialog]; for a
 * list of options use [SingleChoiceDialog].
 */
@Composable
fun TextInputDialog(
    title: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialValue: String = "",
    label: String? = null,
    placeholder: String? = null,
    dismissLabel: String? = null,
    confirmEnabled: (String) -> Boolean = { true },
) {
    var value by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.semantics { paneTitle = title },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = label?.let { { Text(it) } },
                placeholder = placeholder?.let { { Text(it) } },
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm(value)
                },
                enabled = confirmEnabled(value),
            ) { Text(confirmLabel) }
        },
        dismissButton = dismissLabel?.let {
            {
                TextButton(onClick = onDismiss) { Text(it) }
            }
        },
    )
}
