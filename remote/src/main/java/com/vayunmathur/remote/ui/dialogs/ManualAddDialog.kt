package com.vayunmathur.remote.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.HostValidation
import com.vayunmathur.remote.domain.RemoteProtocol

/** Dialog route for adding a Google TV manually by IP address or hostname. */
@Composable
fun ManualAddDialog(
    onContinue: (name: String, host: String, port: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var host by rememberSaveable { mutableStateOf("") }
    var portText by rememberSaveable { mutableStateOf(RemoteProtocol.DEFAULT_REMOTE_PORT.toString()) }

    val normalizedHost = HostValidation.normalizeHost(host)
    val parsedPort = HostValidation.parsePort(portText)
    val hostError = host.isNotEmpty() && normalizedHost == null
    val portError = portText.isNotEmpty() && parsedPort == null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manual_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.manual_name_label)) },
                    placeholder = { Text(stringResource(R.string.manual_name_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(stringResource(R.string.manual_host_label)) },
                    placeholder = { Text(stringResource(R.string.manual_host_placeholder)) },
                    singleLine = true,
                    isError = hostError,
                    supportingText =
                        if (hostError) {
                            { Text(stringResource(R.string.manual_error_invalid_host)) }
                        } else {
                            null
                        },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it },
                    label = { Text(stringResource(R.string.manual_port_label)) },
                    singleLine = true,
                    isError = portError,
                    supportingText =
                        if (portError) {
                            { Text(stringResource(R.string.manual_error_invalid_port)) }
                        } else {
                            null
                        },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val h = normalizedHost ?: return@Button
                    val p = parsedPort ?: return@Button
                    onContinue(name.trim().ifBlank { h }, h, p)
                },
                enabled = normalizedHost != null && parsedPort != null,
            ) {
                Text(stringResource(R.string.manual_action_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
