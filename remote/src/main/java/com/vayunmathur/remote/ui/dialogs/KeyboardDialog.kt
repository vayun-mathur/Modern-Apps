package com.vayunmathur.remote.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.TvImeState
import com.vayunmathur.remote.domain.TvKeyCode

/** Dialog route for sending typed text, backspace, and Enter directly to the Google TV. */
@Composable
fun KeyboardDialog(
    imeState: TvImeState,
    onSendText: (String) -> Unit,
    onSendKey: (Int, RemoteProtocol.KeyDirection) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.keyboard_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    text =
                        if (imeState.hasActiveField) {
                            stringResource(
                                R.string.keyboard_field_active,
                                imeState.fieldLabel.ifBlank { stringResource(R.string.control_search) },
                            )
                        } else {
                            stringResource(R.string.keyboard_field_fallback)
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.keyboard_input_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    FilledTonalButton(
                        onClick = { onSendKey(TvKeyCode.DEL, RemoteProtocol.KeyDirection.SHORT) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.keyboard_action_backspace))
                    }
                    FilledTonalButton(
                        onClick = { onSendKey(TvKeyCode.ENTER, RemoteProtocol.KeyDirection.SHORT) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.keyboard_action_enter))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val toSend = text
                    text = ""
                    onSendText(toSend)
                },
                enabled = text.isNotEmpty(),
            ) {
                Text(stringResource(R.string.keyboard_action_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}
