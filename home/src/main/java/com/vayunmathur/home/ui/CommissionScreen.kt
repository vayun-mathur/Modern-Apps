package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.isValidManualCode
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Phone commissioning flow for one discovered Matter node: the user
 * enters the manual pairing code from the device label, and the code
 * goes to the connected hub, which commissions the device onto its own
 * fabric. Progress on screen is the hub's reported lifecycle, never a
 * local guess: this screen shows COMMISSIONING while the hub works and
 * the hub's own failure text when an attempt does not complete. There is
 * no QR path here — the repo has no reusable in-app QR scanner outside
 * the Camera app, so the manual code is the one entry path.
 */
@Composable
fun CommissionScreen(
    snapshot: HubSnapshotDto?,
    nodeId: Long,
    status: String,
    busy: Boolean,
    onNavigateBack: () -> Unit,
    onCommission: (Long, String) -> Unit,
) {
    val device = snapshot?.devices?.firstOrNull { it.nodeId == nodeId }
    var code by remember { mutableStateOf("") }
    var showInvalid by remember { mutableStateOf(false) }
    val matterState =
        device?.let {
            runCatching { CommissioningState.valueOf(it.commissioningState) }
                .getOrDefault(CommissioningState.DISCOVERED)
        }

    AppScaffold(
        title = stringResource(R.string.matter_code_title),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (device == null) {
                Text(stringResource(R.string.device_missing))
            } else {
                Text(device.name, style = MaterialTheme.typography.titleMedium)
                if (matterState != null) {
                    Text(matterStateText(matterState))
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
                        keyboardType = KeyboardType.Number,
                        singleLine = true,
                        enabled = !busy && matterState != CommissioningState.COMMISSIONING,
                        isError = showInvalid,
                        supportingText =
                            if (showInvalid) stringResource(R.string.matter_code_invalid) else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (isValidManualCode(code)) {
                                onCommission(nodeId, code)
                            } else {
                                showInvalid = true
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
