package com.vayunmathur.euicc.ui.download

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.vayunmathur.euicc.R
import com.vayunmathur.library.ui.IconSim
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SetupAction
import com.vayunmathur.library.ui.SetupScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.R as UiR

/**
 * Some profiles are confirmation-code protected: the carrier issues a second secret
 * alongside the activation code, and the eUICC refuses PrepareDownload without it.
 *
 * See [com.vayunmathur.euicc.platform.DownloadState.AwaitingConfirmationCode].
 */
@Composable
fun ConfirmationCodeContent(
    carrier: String?,
    error: Boolean,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var code by rememberSaveable(carrier, error) { mutableStateOf("") }
    val trimmed = code.trim()
    val canSubmit = trimmed.isNotEmpty()
    SetupScaffold(
        title = stringResource(R.string.confirmation_code_title),
        subtitle = carrier?.let { stringResource(R.string.confirmation_code_text, it) }
            ?: stringResource(R.string.confirmation_code_text_no_carrier),
        icon = { IconSim() },
        primaryAction = SetupAction(
            label = stringResource(UiR.string.continue_label),
            onClick = { onSubmit(trimmed) },
            enabled = canSubmit,
        ),
        secondaryAction = SetupAction(stringResource(UiR.string.cancel), onCancel),
    ) {
        OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            label = { Text(stringResource(R.string.confirmation_code_label)) },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { if (canSubmit) onSubmit(trimmed) }),
            isError = error,
            supportingText = if (error) {
                {
                    Text(
                        stringResource(R.string.confirmation_code_wrong),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
