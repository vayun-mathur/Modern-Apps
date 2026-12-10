package com.vayunmathur.home.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.BleProvisionAccess
import com.vayunmathur.home.domain.MatterCommissioning
import com.vayunmathur.home.domain.WifiValidationError
import com.vayunmathur.home.network.BleHubCandidate
import com.vayunmathur.home.protocol.HubBleContract
import com.vayunmathur.home.protocol.HubProvisionStatus
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconBluetooth
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconVisibilityOff
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text

/**
 * First-boot BLE Wi-Fi provisioning for a Wi-Fi-only hardware Matter hub.
 *
 * Scans for unprovisioned `MA-Hub-*` peripherals advertising
 * [HubBleContract.SERVICE_UUID], writes home Wi-Fi credentials + friendly hub
 * name over GATT, and hands off to the LAN hub screen once the hub reports
 * [HubBleContract.STATE_CONNECTED].
 */
@Composable
fun HubSetupScreen(
    candidates: List<BleHubCandidate>,
    scanning: Boolean,
    provisionStatus: HubProvisionStatus?,
    bluetoothReady: Boolean,
    onNavigateBack: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onProvision: (address: String, ssid: String, psk: String, hubName: String) -> Unit,
    onOpenProvisionedHub: (hubId: String, ip: String, port: Int, hubName: String) -> Unit,
    checkBluetoothReady: () -> Boolean = { bluetoothReady },
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val checkBlePermission = {
        !BleProvisionAccess.requiresRuntimeGrant(Build.VERSION.SDK_INT) ||
            BleProvisionAccess.PERMISSIONS.all { perm ->
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            }
    }
    var hasBlePermission by remember { mutableStateOf(checkBlePermission()) }
    var isBluetoothReady by remember(bluetoothReady) { mutableStateOf(bluetoothReady) }
    val bleLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            hasBlePermission = results.values.all { it }
            isBluetoothReady = checkBluetoothReady()
            if (hasBlePermission && isBluetoothReady) onStartScan()
        }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    hasBlePermission = checkBlePermission()
                    isBluetoothReady = checkBluetoothReady()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(hasBlePermission, isBluetoothReady) {
        if (hasBlePermission && isBluetoothReady) {
            onStartScan()
        }
    }
    DisposableEffect(Unit) {
        onDispose { onStopScan() }
    }

    var selectedAddress by remember { mutableStateOf<String?>(null) }
    var ssid by remember { mutableStateOf("") }
    var psk by remember { mutableStateOf("") }
    var showPsk by remember { mutableStateOf(false) }
    var hubName by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<WifiValidationError?>(null) }

    val selected = candidates.firstOrNull { it.address == selectedAddress } ?: candidates.firstOrNull()
    val inProgress = provisionStatus?.state == HubBleContract.STATE_CONNECTING
    val ssidError =
        validationError?.takeIf {
            it == WifiValidationError.EMPTY_SSID || it == WifiValidationError.SSID_TOO_LONG
        }
    val pskError =
        validationError?.takeIf {
            it == WifiValidationError.PSK_TOO_SHORT || it == WifiValidationError.PSK_TOO_LONG
        }
    val submitProvision = {
        val target = selected
        if (target != null && !inProgress) {
            val trimmedSsid = ssid.trim()
            val err = MatterCommissioning.validateWifiCredentials(trimmedSsid, psk)
            if (err != null) {
                validationError = err
            } else {
                onProvision(target.address, trimmedSsid, psk, hubName.trim())
            }
        }
    }

    AppScaffold(
        title = stringResource(R.string.setup_title),
        onNavigateBack = onNavigateBack,
        isRefreshing = scanning || inProgress,
        onRefresh = {
            hasBlePermission = checkBlePermission()
            isBluetoothReady = checkBluetoothReady()
            if (hasBlePermission && isBluetoothReady) onStartScan()
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.setup_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!hasBlePermission) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.setup_ble_permission_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(stringResource(R.string.setup_ble_permission_body))
                        Button(
                            onClick = { bleLauncher.launch(BleProvisionAccess.PERMISSIONS.toTypedArray()) },
                        ) { Text(stringResource(R.string.setup_ble_permission_allow)) }
                    }
                }
            } else if (!isBluetoothReady) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.setup_bt_off))
                        OutlinedButton(
                            onClick = {
                                isBluetoothReady = checkBluetoothReady()
                                if (isBluetoothReady) onStartScan()
                            },
                        ) { Text(stringResource(R.string.picker_retry)) }
                    }
                }
            } else {
                OutlinedButton(
                    onClick = onStartScan,
                    enabled = !inProgress,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.setup_scan)) }

                if (candidates.isEmpty()) {
                    Text(
                        stringResource(R.string.setup_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    candidates.forEach { hub ->
                        val isSelected = selected?.address == hub.address
                        Card(
                            onClick = { selectedAddress = hub.address },
                            enabled = !inProgress && !isSelected,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            ListItem(
                                headlineContent = {
                                    Text(hub.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    Text(
                                        "${hub.address} · ${hub.rssi} dBm",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingContent = { IconBluetooth() },
                                trailingContent = {
                                    OutlinedButton(
                                        onClick = { selectedAddress = hub.address },
                                        enabled = !inProgress && !isSelected,
                                    ) {
                                        Text(
                                            stringResource(
                                                if (isSelected) {
                                                    R.string.setup_selected_label
                                                } else {
                                                    R.string.setup_select
                                                },
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }

                if (selected != null) {
                    Text(
                        stringResource(R.string.setup_selected, selected.name),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LabeledTextField(
                        value = ssid,
                        onValueChange = {
                            ssid = it
                            validationError = null
                        },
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
                        onValueChange = {
                            psk = it
                            validationError = null
                        },
                        label = stringResource(R.string.setup_psk_label),
                        singleLine = true,
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                        visualTransformation =
                            if (showPsk) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPsk = !showPsk }) {
                                if (showPsk) IconVisibilityOff() else IconVisible()
                            }
                        },
                        enabled = !inProgress,
                        isError = pskError != null,
                        supportingText = pskError?.let { wifiValidationMessage(it) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LabeledTextField(
                        value = hubName,
                        onValueChange = { hubName = it },
                        label = stringResource(R.string.setup_hub_name_label),
                        placeholder = stringResource(R.string.setup_hub_name_hint),
                        singleLine = true,
                        imeAction = ImeAction.Done,
                        keyboardActions = KeyboardActions(onDone = { submitProvision() }),
                        enabled = !inProgress,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = submitProvision,
                        enabled = !inProgress,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.setup_send)) }
                }
            }

            if (provisionStatus != null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = provisionStatus.detail.ifBlank { provisionStatus.state },
                            color =
                                if (provisionStatus.state == HubBleContract.STATE_FAILED) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                        )
                        if (
                            provisionStatus.state == HubBleContract.STATE_CONNECTED &&
                            provisionStatus.ip.isNotBlank()
                        ) {
                            Button(
                                onClick = {
                                    onOpenProvisionedHub(
                                        provisionStatus.hubId.ifBlank { selected?.name ?: "hub" },
                                        provisionStatus.ip,
                                        provisionStatus.port,
                                        hubName.trim().ifBlank { selected?.name ?: "Matter Hub" },
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.setup_connected_open)) }
                        }
                    }
                }
            }
        }
    }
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
