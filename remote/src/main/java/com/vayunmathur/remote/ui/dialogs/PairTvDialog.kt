package com.vayunmathur.remote.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.PairingPhase
import com.vayunmathur.remote.domain.PairingProtocol
import com.vayunmathur.remote.domain.PairingUiState

/** Dialog route guiding the user through the 6-character hex PIN pairing with a Google TV. */
@Composable
fun PairTvDialog(
    state: PairingUiState,
    onSubmitCode: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    var rawCode by rememberSaveable(state.host, state.remotePort) { mutableStateOf("") }
    val codeValid = PairingProtocol.isValidCodeFormat(rawCode)
    val canType =
        state.phase == PairingPhase.AWAITING_CODE || state.phase == PairingPhase.BAD_CODE
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(canType) {
        if (canType) runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.pair_dialog_title, state.name.ifBlank { state.host }))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                val statusMessage =
                    when (state.phase) {
                        PairingPhase.IDLE,
                        PairingPhase.CONNECTING,
                        -> stringResource(R.string.pair_status_connecting)
                        PairingPhase.AWAITING_CODE -> stringResource(R.string.pair_status_waiting_code)
                        PairingPhase.VERIFYING -> stringResource(R.string.pair_status_verifying)
                        PairingPhase.BAD_CODE -> stringResource(R.string.pair_error_bad_code)
                        PairingPhase.FAILED -> stringResource(R.string.pair_error_failed, state.errorDetail)
                        PairingPhase.SUCCEEDED -> stringResource(R.string.msg_paired, state.name)
                    }
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color =
                        if (state.phase == PairingPhase.BAD_CODE || state.phase == PairingPhase.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
                if (canType) {
                    OutlinedTextField(
                        value = rawCode,
                        onValueChange = { input ->
                            if (input.length <= 8) rawCode = input.uppercase()
                        },
                        label = { Text(stringResource(R.string.pair_code_label)) },
                        placeholder = { Text(stringResource(R.string.pair_code_placeholder)) },
                        singleLine = true,
                        isError = rawCode.isNotEmpty() && !codeValid,
                        supportingText =
                            if (rawCode.isNotEmpty() && !codeValid) {
                                { Text(stringResource(R.string.pair_code_invalid)) }
                            } else {
                                null
                            },
                        keyboardOptions =
                            KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Done,
                            ),
                        keyboardActions =
                            KeyboardActions(
                                onDone = { if (codeValid) onSubmitCode(rawCode) },
                            ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    )
                }
            }
        },
        confirmButton = {
            when (state.phase) {
                PairingPhase.FAILED ->
                    Button(onClick = onRetry) {
                        Text(stringResource(R.string.pair_action_retry))
                    }
                else ->
                    Button(
                        onClick = { onSubmitCode(rawCode) },
                        enabled = canType && codeValid,
                    ) {
                        Text(stringResource(R.string.pair_action_confirm))
                    }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
