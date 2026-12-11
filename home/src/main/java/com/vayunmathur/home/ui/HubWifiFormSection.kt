package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.WifiValidationError
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconVisibilityOff
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Wi-Fi credential and friendly-name form for BLE hub onboarding. */
@Composable
fun HubWifiFormSection(
    selectedHubName: String,
    ssid: String,
    psk: String,
    showPsk: Boolean,
    hubName: String,
    inProgress: Boolean,
    validationError: WifiValidationError?,
    onSsidChange: (String) -> Unit,
    onPskChange: (String) -> Unit,
    onToggleShowPsk: () -> Unit,
    onHubNameChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val ssidError =
        validationError?.takeIf {
            it == WifiValidationError.EMPTY_SSID || it == WifiValidationError.SSID_TOO_LONG
        }
    val pskError =
        validationError?.takeIf {
            it == WifiValidationError.PSK_TOO_SHORT || it == WifiValidationError.PSK_TOO_LONG
        }
    val pskToggleDescription =
        stringResource(if (showPsk) R.string.setup_hide_password else R.string.setup_show_password)
    Text(
        stringResource(R.string.setup_selected, selectedHubName),
        style = MaterialTheme.typography.titleSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { heading() },
    )
    LabeledTextField(
        value = ssid,
        onValueChange = onSsidChange,
        label = stringResource(R.string.setup_ssid_label),
        singleLine = true,
        imeAction = ImeAction.Next,
        enabled = !inProgress,
        isError = ssidError != null,
        supportingText = ssidError?.let { wifiValidationMessage(it) },
        modifier = Modifier.fillMaxWidth(),
    )
    LabeledTextField(
        value = psk,
        onValueChange = onPskChange,
        label = stringResource(R.string.setup_psk_label),
        singleLine = true,
        keyboardType = KeyboardType.Password,
        imeAction = ImeAction.Next,
        visualTransformation = if (showPsk) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(
                onClick = onToggleShowPsk,
                modifier = Modifier.semantics { contentDescription = pskToggleDescription },
            ) {
                if (showPsk) {
                    IconVisibilityOff(modifier = Modifier.clearAndSetSemantics {})
                } else {
                    IconVisible(modifier = Modifier.clearAndSetSemantics {})
                }
            }
        },
        enabled = !inProgress,
        isError = pskError != null,
        supportingText = pskError?.let { wifiValidationMessage(it) },
        modifier = Modifier.fillMaxWidth(),
    )
    LabeledTextField(
        value = hubName,
        onValueChange = onHubNameChange,
        label = stringResource(R.string.setup_hub_name_label),
        placeholder = stringResource(R.string.setup_hub_name_hint),
        singleLine = true,
        imeAction = ImeAction.Done,
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        enabled = !inProgress,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = onSubmit,
        enabled = !inProgress,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.setup_send)) }
}

@Composable
internal fun wifiValidationMessage(error: WifiValidationError): String =
    stringResource(
        when (error) {
            WifiValidationError.EMPTY_SSID -> R.string.setup_err_empty_ssid
            WifiValidationError.SSID_TOO_LONG -> R.string.setup_err_ssid_long
            WifiValidationError.PSK_TOO_SHORT -> R.string.setup_err_psk_short
            WifiValidationError.PSK_TOO_LONG -> R.string.setup_err_psk_long
        },
    )
