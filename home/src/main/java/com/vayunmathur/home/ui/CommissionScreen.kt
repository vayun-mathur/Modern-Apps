package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.MatterCommissioning
import com.vayunmathur.home.domain.WifiValidationError
import com.vayunmathur.home.domain.isValidManualCode
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconVisibilityOff
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Phone commissioning flow: either pair a specific already-discovered node
 * ([nodeId] non-null) or pair any new Matter-over-Thread / Matter-over-Wi-Fi
 * device via its QR payload (`MT:...`) or 11/21-digit manual pairing code.
 */
@Composable
fun CommissionScreen(
    snapshot: HubSnapshotDto?,
    nodeId: Long?,
    status: String,
    busy: Boolean,
    onNavigateBack: () -> Unit,
    onCommissionNode: (Long, String) -> Unit,
    onCommissionPayload: (payload: String, wifiSsid: String, wifiPsk: String, name: String) -> Unit,
    initialShowInvalid: Boolean = false,
    focusCodeField: Boolean = false,
) {
    val device = nodeId?.let { id -> snapshot?.devices?.firstOrNull { it.nodeId == id } }
    val codeFocusRequester = remember { FocusRequester() }
    LaunchedEffect(focusCodeField) {
        if (focusCodeField) codeFocusRequester.requestFocus()
    }
    var code by rememberSaveable(nodeId) { mutableStateOf("") }
    var deviceName by rememberSaveable(nodeId) { mutableStateOf("") }
    var wifiSsid by rememberSaveable(nodeId) { mutableStateOf("") }
    // Keep Wi-Fi passphrase out of saved instance state.
    var wifiPsk by remember(nodeId) { mutableStateOf("") }
    var showWifiPsk by remember(nodeId) { mutableStateOf(false) }
    var showInvalid by rememberSaveable(nodeId) { mutableStateOf(initialShowInvalid) }
    var wifiError by remember(nodeId) { mutableStateOf<WifiValidationError?>(null) }

    val matterState =
        device?.let {
            runCatching { CommissioningState.valueOf(it.commissioningState) }
                .getOrDefault(CommissioningState.DISCOVERED)
        }
    val canSubmit = !busy && matterState != CommissioningState.COMMISSIONING
    val ssidError =
        wifiError?.takeIf {
            it == WifiValidationError.EMPTY_SSID || it == WifiValidationError.SSID_TOO_LONG
        }
    val pskError =
        wifiError?.takeIf {
            it == WifiValidationError.PSK_TOO_SHORT || it == WifiValidationError.PSK_TOO_LONG
        }
    val pskToggleDescription =
        stringResource(if (showWifiPsk) R.string.setup_hide_password else R.string.setup_show_password)
    val submitCommission = {
        if (canSubmit) {
            if (nodeId != null) {
                if (isValidManualCode(code)) {
                    onCommissionNode(nodeId, MatterCommissioning.normalizePayload(code))
                } else {
                    showInvalid = true
                }
            } else {
                val trimmedSsid = wifiSsid.trim()
                val hasWifiInput = trimmedSsid.isNotEmpty() || wifiPsk.isNotEmpty()
                val credError =
                    if (hasWifiInput) {
                        MatterCommissioning.validateWifiCredentials(trimmedSsid, wifiPsk)
                    } else {
                        null
                    }
                if (!MatterCommissioning.isValidPayload(code)) {
                    showInvalid = true
                } else if (credError != null) {
                    wifiError = credError
                } else {
                    onCommissionPayload(
                        MatterCommissioning.normalizePayload(code),
                        trimmedSsid,
                        wifiPsk,
                        deviceName.trim(),
                    )
                }
            }
        }
    }

    AppScaffold(
        title = stringResource(R.string.matter_code_title),
        onNavigateBack = onNavigateBack,
        isRefreshing = busy,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (nodeId != null && device == null) {
                    Text(stringResource(R.string.device_missing))
                } else {
                    if (device != null) {
                        Text(
                            device.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (matterState != null) {
                            Text(
                                matterStateText(matterState),
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                    if (matterState != CommissioningState.OPERATIONAL) {
                        Text(
                            stringResource(R.string.matter_code_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        LabeledTextField(
                            value = code,
                            onValueChange = {
                                code = it
                                showInvalid = false
                            },
                            label = stringResource(R.string.matter_code_label),
                            placeholder = stringResource(R.string.matter_code_hint),
                            singleLine = true,
                            imeAction = if (nodeId == null) ImeAction.Next else ImeAction.Done,
                            keyboardActions =
                                if (nodeId == null) {
                                    KeyboardActions.Default
                                } else {
                                    KeyboardActions(onDone = { submitCommission() })
                                },
                            enabled = canSubmit,
                            isError = showInvalid,
                            supportingText =
                                if (showInvalid) stringResource(R.string.matter_code_invalid) else null,
                            modifier = Modifier.fillMaxWidth().focusRequester(codeFocusRequester),
                        )
                        if (nodeId == null) {
                            LabeledTextField(
                                value = deviceName,
                                onValueChange = { deviceName = it },
                                label = stringResource(R.string.matter_device_name_label),
                                singleLine = true,
                                imeAction = ImeAction.Next,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                stringResource(R.string.matter_wifi_hint),
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.semantics { heading() },
                            )
                            LabeledTextField(
                                value = wifiSsid,
                                onValueChange = {
                                    wifiSsid = it
                                    wifiError = null
                                },
                                label = stringResource(R.string.setup_ssid_label),
                                singleLine = true,
                                imeAction = ImeAction.Next,
                                enabled = !busy,
                                isError = ssidError != null,
                                supportingText = ssidError?.let { wifiValidationMessage(it) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            LabeledTextField(
                                value = wifiPsk,
                                onValueChange = {
                                    wifiPsk = it
                                    wifiError = null
                                },
                                label = stringResource(R.string.setup_psk_label),
                                singleLine = true,
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                                keyboardActions = KeyboardActions(onDone = { submitCommission() }),
                                visualTransformation =
                                    if (showWifiPsk) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(
                                        onClick = { showWifiPsk = !showWifiPsk },
                                        modifier = Modifier.semantics { contentDescription = pskToggleDescription },
                                    ) {
                                        if (showWifiPsk) {
                                            IconVisibilityOff(modifier = Modifier.clearAndSetSemantics {})
                                        } else {
                                            IconVisible(modifier = Modifier.clearAndSetSemantics {})
                                        }
                                    }
                                },
                                enabled = !busy,
                                isError = pskError != null,
                                supportingText = pskError?.let { wifiValidationMessage(it) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Button(
                            onClick = submitCommission,
                            enabled = canSubmit,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.matter_code_start))
                        }
                    }
                }
                if (status.isNotBlank()) {
                    Text(
                        status,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }
}
