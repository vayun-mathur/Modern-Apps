package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.MatterCommissioning
import com.vayunmathur.home.domain.WifiValidationError
import com.vayunmathur.home.domain.isValidManualCode
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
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
) {
    val device = nodeId?.let { id -> snapshot?.devices?.firstOrNull { it.nodeId == id } }
    var code by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf("") }
    var wifiSsid by remember { mutableStateOf("") }
    var wifiPsk by remember { mutableStateOf("") }
    var showInvalid by remember { mutableStateOf(false) }
    var wifiError by remember { mutableStateOf<WifiValidationError?>(null) }

    val matterState =
        device?.let {
            runCatching { CommissioningState.valueOf(it.commissioningState) }
                .getOrDefault(CommissioningState.DISCOVERED)
        }

    AppScaffold(
        title = stringResource(R.string.matter_code_title),
        onNavigateBack = onNavigateBack,
        isRefreshing = busy,
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (nodeId != null && device == null) {
                Text(stringResource(R.string.device_missing))
            } else {
                if (device != null) {
                    Text(device.name, style = MaterialTheme.typography.titleMedium)
                    if (matterState != null) {
                        Text(matterStateText(matterState))
                    }
                }
                if (matterState != CommissioningState.OPERATIONAL) {
                    Text(stringResource(R.string.matter_code_body))
                    LabeledTextField(
                        value = code,
                        onValueChange = {
                            code = it
                            showInvalid = false
                        },
                        label = stringResource(R.string.matter_code_label),
                        placeholder = stringResource(R.string.matter_code_hint),
                        singleLine = true,
                        enabled = !busy && matterState != CommissioningState.COMMISSIONING,
                        isError = showInvalid,
                        supportingText =
                            if (showInvalid) stringResource(R.string.matter_code_invalid) else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (nodeId == null) {
                        LabeledTextField(
                            value = deviceName,
                            onValueChange = { deviceName = it },
                            label = stringResource(R.string.matter_device_name_label),
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            stringResource(R.string.matter_wifi_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        LabeledTextField(
                            value = wifiSsid,
                            onValueChange = {
                                wifiSsid = it
                                wifiError = null
                            },
                            label = stringResource(R.string.setup_ssid_label),
                            singleLine = true,
                            enabled = !busy,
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
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        wifiError?.let { err ->
                            Text(
                                wifiValidationMessage(err),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    Button(
                        onClick = {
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
                        },
                        enabled = !busy && matterState != CommissioningState.COMMISSIONING,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.matter_code_start))
                    }
                }
            }
            if (status.isNotBlank()) {
                Text(status, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
