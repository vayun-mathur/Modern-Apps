package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.home.R
import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.domain.AutomationActionKind
import com.vayunmathur.home.domain.AutomationRule
import com.vayunmathur.home.domain.AutomationTrigger
import com.vayunmathur.home.domain.HomeNetwork
import com.vayunmathur.home.domain.WifiValidationError
import com.vayunmathur.home.network.BleHubCandidate
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.platform.ClientPhase
import com.vayunmathur.home.platform.SharingCode
import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.DoorLockAttribute
import com.vayunmathur.home.protocol.EndpointDto
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HubBleContract
import com.vayunmathur.home.protocol.HubInfoDto
import com.vayunmathur.home.protocol.HubProvisionStatus
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.HumidityAttribute
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.MatterDeviceType
import com.vayunmathur.home.protocol.OccupancyAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.RoomDto
import com.vayunmathur.home.protocol.TemperatureAttribute
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val TV = "spec:width=960dp,height=540dp,dpi=320"

private val translateRememberedHub =
    RememberedHub(
        hubId = "hub-rw612-last",
        name = "Workshop Hub",
        host = "192.168.1.45",
        port = HomeContract.DEFAULT_PORT,
    )

private val translateIncompatibleHub =
    DiscoveredHub(
        hubId = "hub-old-01",
        name = "Legacy Hub",
        host = "192.168.1.49",
        port = HomeContract.DEFAULT_PORT,
        protocolVersion = 1,
    )

private val translateBleCandidates =
    listOf(
        BleHubCandidate("AA:BB:CC:DD:EE:01", "MA-Hub-EE01", -52),
        BleHubCandidate("AA:BB:CC:DD:EE:02", "MA-Hub-EE02", -67),
    )

private val translateEmptyHubSnapshot =
    HubSnapshotDto(
        hubId = "hub-rw612-01",
        hubName = "Matter Hub",
        rooms = emptyList(),
        devices = emptyList(),
        attributes = emptyList(),
        hubInfo =
            HubInfoDto(
                firmwareVersion = "0.1.0",
                wifiSsid = "HomeWiFi",
                threadActive = false,
            ),
    )

private val translateCardsSnapshot =
    HubSnapshotDto(
        hubId = "hub-rw612-01",
        hubName = "Matter Hub",
        rooms = listOf(RoomDto("living-room", "Living room")),
        devices =
            listOf(
                DeviceDto(
                    nodeId = 2001L,
                    name = "Desk Dimmer",
                    roomId = "living-room",
                    endpoints = listOf(EndpointDto(1, listOf(ClusterId.LEVEL_CONTROL))),
                    deviceType = MatterDeviceType.DIMMABLE_LIGHT,
                ),
                DeviceDto(
                    nodeId = 2002L,
                    name = "Porch Sensor",
                    roomId = null,
                    endpoints = listOf(EndpointDto(1, listOf(ClusterId.TEMPERATURE_MEASUREMENT))),
                    reachable = false,
                    deviceType = MatterDeviceType.TEMPERATURE_SENSOR,
                ),
            ),
        attributes =
            listOf(
                AttributeDto(2001L, 1, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, "180"),
            ),
    )

private val translateRichDeviceSnapshot =
    HubSnapshotDto(
        hubId = "hub-rw612-01",
        hubName = "Matter Hub",
        rooms = listOf(RoomDto("entry", "Entryway")),
        devices =
            listOf(
                DeviceDto(
                    nodeId = 3001L,
                    name = "Front Door Module",
                    roomId = "entry",
                    endpoints =
                        listOf(
                            EndpointDto(
                                1,
                                listOf(
                                    ClusterId.ON_OFF,
                                    ClusterId.DOOR_LOCK,
                                    ClusterId.TEMPERATURE_MEASUREMENT,
                                    ClusterId.RELATIVE_HUMIDITY,
                                    ClusterId.OCCUPANCY_SENSING,
                                ),
                            ),
                        ),
                    commissioningState = "DISCOVERED",
                    vendorId = 65521,
                    productId = 32769,
                    deviceType = MatterDeviceType.DOOR_LOCK,
                ),
                DeviceDto(
                    nodeId = 3002L,
                    name = "Patio Lock",
                    roomId = "entry",
                    endpoints =
                        listOf(
                            EndpointDto(
                                1,
                                listOf(ClusterId.DOOR_LOCK, ClusterId.OCCUPANCY_SENSING),
                            ),
                        ),
                    commissioningState = "OPERATIONAL",
                    deviceType = MatterDeviceType.DOOR_LOCK,
                ),
                DeviceDto(
                    nodeId = 3003L,
                    name = "Garage Bridge",
                    roomId = "entry",
                    endpoints = emptyList(),
                    commissioningState = "FAILED",
                ),
                DeviceDto(
                    nodeId = 3004L,
                    name = "Hallway Relay",
                    roomId = "entry",
                    endpoints = emptyList(),
                    commissioningState = "COMMISSIONING",
                ),
            ),
        attributes =
            listOf(
                AttributeDto(3001L, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "false"),
                AttributeDto(3001L, 1, ClusterId.DOOR_LOCK, DoorLockAttribute.LOCK_STATE, "1"),
                AttributeDto(3001L, 1, ClusterId.TEMPERATURE_MEASUREMENT, TemperatureAttribute.MEASURED_VALUE, "2150"),
                AttributeDto(3001L, 1, ClusterId.RELATIVE_HUMIDITY, HumidityAttribute.MEASURED_VALUE, "4800"),
                AttributeDto(3001L, 1, ClusterId.OCCUPANCY_SENSING, OccupancyAttribute.OCCUPANCY, "1"),
                AttributeDto(3002L, 1, ClusterId.DOOR_LOCK, DoorLockAttribute.LOCK_STATE, "2"),
                AttributeDto(3002L, 1, ClusterId.OCCUPANCY_SENSING, OccupancyAttribute.OCCUPANCY, "0"),
            ),
    )

private val translateEditRule =
    AutomationRule(
        id = "fixture-edit-1",
        name = "Evening dim",
        trigger = AutomationTrigger.LEAVE_HOME,
        actionKind = AutomationActionKind.MATTER_DEVICE,
        useLevel = true,
        level = 128,
    )

@Composable
private fun TranslateSnackbar(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shape = MaterialTheme.shapes.extraSmall,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}

/**
 * Translator-context screenshot previews (`group = "translate"`) covering every
 * non-store UI state in `:home` so `metadata_data/photos/home/strings.json`
 * records exact red-box bounding rects for all translatable UI strings.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-hub-picker-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90HubPickerEmpty() {
        DynamicTheme(darkTheme = true) {
            HubPickerScreen(
                hubs = emptyList(),
                lastHub = translateRememberedHub,
                phase = ClientPhase.FAILED,
                status = "",
                localNetworkBlocked = false,
                onPick = {},
                onRetry = {},
                onSetupNewHub = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-hub-picker-blocked", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91HubPickerBlocked() {
        DynamicTheme(darkTheme = true) {
            HubPickerScreen(
                hubs = listOf(translateIncompatibleHub),
                lastHub = null,
                phase = ClientPhase.FAILED,
                status = "",
                localNetworkBlocked = true,
                onPick = {},
                onRetry = {},
                onSetupNewHub = {},
                requiresLocalNetworkGrant = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-hub-setup-ble-permission", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92HubSetupBlePermission() {
        DynamicTheme(darkTheme = true) {
            HubSetupScreen(
                candidates = emptyList(),
                scanning = false,
                provisionStatus = null,
                bluetoothReady = true,
                onNavigateBack = {},
                onStartScan = {},
                onStopScan = {},
                onProvision = { _, _, _, _ -> },
                onOpenProvisionedHub = { _, _, _, _ -> },
                blePermissionGranted = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-hub-setup-bt-off", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93HubSetupBtOff() {
        DynamicTheme(darkTheme = true) {
            HubSetupScreen(
                candidates = emptyList(),
                scanning = false,
                provisionStatus =
                    HubProvisionStatus(
                        state = HubBleContract.STATE_CONNECTED,
                        hubId = "hub-rw612-01",
                        ip = "192.168.1.42",
                        port = HomeContract.DEFAULT_PORT,
                        detail = "Connected to HomeWiFi",
                    ),
                bluetoothReady = false,
                onNavigateBack = {},
                onStartScan = {},
                onStopScan = {},
                onProvision = { _, _, _, _ -> },
                onOpenProvisionedHub = { _, _, _, _ -> },
                blePermissionGranted = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-hub-setup-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94HubSetupEmpty() {
        DynamicTheme(darkTheme = true) {
            HubSetupScreen(
                candidates = emptyList(),
                scanning = false,
                provisionStatus = null,
                bluetoothReady = true,
                onNavigateBack = {},
                onStartScan = {},
                onStopScan = {},
                onProvision = { _, _, _, _ -> },
                onOpenProvisionedHub = { _, _, _, _ -> },
                blePermissionGranted = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-hub-setup-multi", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95HubSetupMulti() {
        DynamicTheme(darkTheme = true) {
            HubSetupScreen(
                candidates = translateBleCandidates,
                scanning = false,
                provisionStatus = null,
                bluetoothReady = true,
                onNavigateBack = {},
                onStartScan = {},
                onStopScan = {},
                onProvision = { _, _, _, _ -> },
                onOpenProvisionedHub = { _, _, _, _ -> },
                blePermissionGranted = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-wifi-form-ssid-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96WifiFormSsidErrors() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.setup_title),
                onNavigateBack = {},
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HubWifiFormSection(
                        selectedHubName = "MA-Hub-EE01",
                        ssid = "",
                        psk = "secret123",
                        showPsk = true,
                        hubName = "Living Room Hub",
                        inProgress = false,
                        validationError = WifiValidationError.EMPTY_SSID,
                        onSsidChange = {},
                        onPskChange = {},
                        onToggleShowPsk = {},
                        onHubNameChange = {},
                        onSubmit = {},
                    )
                    HubWifiFormSection(
                        selectedHubName = "MA-Hub-EE02",
                        ssid = "A-Very-Long-WiFi-Network-Name-Exceeding-32-Bytes",
                        psk = "",
                        showPsk = false,
                        hubName = "",
                        inProgress = false,
                        validationError = WifiValidationError.SSID_TOO_LONG,
                        onSsidChange = {},
                        onPskChange = {},
                        onToggleShowPsk = {},
                        onHubNameChange = {},
                        onSubmit = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-wifi-form-psk-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97WifiFormPskErrors() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.setup_title),
                onNavigateBack = {},
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HubWifiFormSection(
                        selectedHubName = "MA-Hub-EE01",
                        ssid = "HomeWiFi",
                        psk = "short",
                        showPsk = true,
                        hubName = "Matter Hub",
                        inProgress = false,
                        validationError = WifiValidationError.PSK_TOO_SHORT,
                        onSsidChange = {},
                        onPskChange = {},
                        onToggleShowPsk = {},
                        onHubNameChange = {},
                        onSubmit = {},
                    )
                    HubWifiFormSection(
                        selectedHubName = "MA-Hub-EE02",
                        ssid = "HomeWiFi",
                        psk = "p".repeat(65),
                        showPsk = true,
                        hubName = "Matter Hub",
                        inProgress = false,
                        validationError = WifiValidationError.PSK_TOO_LONG,
                        onSsidChange = {},
                        onPskChange = {},
                        onToggleShowPsk = {},
                        onHubNameChange = {},
                        onSubmit = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-hub-waiting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98HubWaiting() {
        DynamicTheme(darkTheme = true) {
            HubScreen(
                snapshot = null,
                status = "",
                busy = true,
                onNavigateBack = {},
                onOpenDevice = {},
                onAddDevice = {},
                onDisconnect = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-hub-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99HubEmpty() {
        DynamicTheme(darkTheme = true) {
            HubScreen(
                snapshot = translateEmptyHubSnapshot,
                status = "",
                busy = false,
                onNavigateBack = {},
                onOpenDevice = {},
                onAddDevice = {},
                onDisconnect = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99a-hub-device-cards", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aHubDeviceCards() {
        DynamicTheme(darkTheme = true) {
            HubScreen(
                snapshot = translateCardsSnapshot,
                status = "",
                busy = false,
                onNavigateBack = {},
                onOpenDevice = {},
                onAddDevice = {},
                onDisconnect = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99b-device-missing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bDeviceMissing() {
        DynamicTheme(darkTheme = true) {
            DeviceScreen(
                snapshot = null,
                nodeId = 9999L,
                status = "",
                sharingCode = null,
                onNavigateBack = {},
                onCommand = { _, _, _, _, _ -> },
                onOpenCommission = {},
                onRename = { _, _ -> },
                onOpenSharingWindow = {},
                onRemove = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99c-device-sensors-lock", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cDeviceSensorsLock() {
        DynamicTheme(darkTheme = true) {
            DeviceScreen(
                snapshot = translateRichDeviceSnapshot,
                nodeId = 3001L,
                status = "",
                sharingCode = null,
                onNavigateBack = {},
                onCommand = { _, _, _, _, _ -> },
                onOpenCommission = {},
                onRename = { _, _ -> },
                onOpenSharingWindow = {},
                onRemove = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99d-device-unlocked-share", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dDeviceUnlockedShare() {
        DynamicTheme(darkTheme = true) {
            DeviceScreen(
                snapshot = translateRichDeviceSnapshot,
                nodeId = 3002L,
                status = "",
                sharingCode =
                    SharingCode(
                        nodeId = 3002L,
                        manualCode = "3497-011-2332",
                        qrCode = "MT:Y.K9042C00KA0648G00",
                    ),
                onNavigateBack = {},
                onCommand = { _, _, _, _, _ -> },
                onOpenCommission = {},
                onRename = { _, _ -> },
                onOpenSharingWindow = {},
                onRemove = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99e-device-failed-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99eDeviceFailedEmpty() {
        DynamicTheme(darkTheme = true) {
            DeviceScreen(
                snapshot = translateRichDeviceSnapshot,
                nodeId = 3003L,
                status = "",
                sharingCode = null,
                onNavigateBack = {},
                onCommand = { _, _, _, _, _ -> },
                onOpenCommission = {},
                onRename = { _, _ -> },
                onOpenSharingWindow = {},
                onRemove = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99f-device-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fDevicePlaceholder() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(modifier = Modifier.padding(padding)) {
                    DeviceDetailPlaceholder(onAddDevice = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99g-commission-invalid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99gCommissionInvalid() {
        DynamicTheme(darkTheme = true) {
            CommissionScreen(
                snapshot = translateRichDeviceSnapshot,
                nodeId = null,
                status = "",
                busy = false,
                onNavigateBack = {},
                onCommissionNode = { _, _ -> },
                onCommissionPayload = { _, _, _, _ -> },
                initialShowInvalid = true,
                focusCodeField = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99h-commission-operational", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99hCommissionOperational() {
        DynamicTheme(darkTheme = true) {
            CommissionScreen(
                snapshot = translateRichDeviceSnapshot,
                nodeId = 3002L,
                status = "",
                busy = false,
                onNavigateBack = {},
                onCommissionNode = { _, _ -> },
                onCommissionPayload = { _, _, _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99i-commission-progress", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99iCommissionProgress() {
        DynamicTheme(darkTheme = true) {
            CommissionScreen(
                snapshot = translateRichDeviceSnapshot,
                nodeId = 3004L,
                status = "",
                busy = true,
                onNavigateBack = {},
                onCommissionNode = { _, _ -> },
                onCommissionPayload = { _, _, _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99j-automations-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99jAutomationsEmpty() {
        DynamicTheme(darkTheme = true) {
            AutomationsScreen(
                enabled = false,
                homeNetworks = emptyList(),
                rules = emptyList(),
                results = emptyList(),
                currentNetworkLabel = null,
                manualSsid = "",
                onManualSsidChange = {},
                onNavigateBack = {},
                onEnabledChange = {},
                onUseCurrentWifi = {},
                onAddManualNetwork = {},
                onRemoveNetwork = {},
                onAddRule = {},
                onEditRule = {},
                onToggleRule = { _, _ -> },
                onDeleteRule = {},
                snackbarHost = {
                    TranslateSnackbar(stringResource(R.string.auto_current_wifi_unavailable))
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99k-automations-bssid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99kAutomationsBssid() {
        DynamicTheme(darkTheme = true) {
            AutomationsScreen(
                enabled = true,
                homeNetworks = listOf(HomeNetwork(ssid = "", bssid = "aa:bb:cc:dd:ee:ff")),
                rules = emptyList(),
                results = emptyList(),
                currentNetworkLabel = "HomeWiFi",
                manualSsid = "",
                onManualSsidChange = {},
                onNavigateBack = {},
                onEnabledChange = {},
                onUseCurrentWifi = {},
                onAddManualNetwork = {},
                onRemoveNetwork = {},
                onAddRule = {},
                onEditRule = {},
                onToggleRule = { _, _ -> },
                onDeleteRule = {},
                snackbarHost = {
                    TranslateSnackbar(stringResource(R.string.auto_save_failed))
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99l-automation-editor-device", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99lAutomationEditorDevice() {
        DynamicTheme(darkTheme = true) {
            AutomationEditorScreen(
                existing = translateEditRule,
                snapshot = null,
                onNavigateBack = {},
                onSave = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99m-tv-hubs-empty", device = TV, group = "translate")
    @Composable
    fun Preview99mTvHubsEmpty() {
        HomeTvTheme {
            TvHubPickerScreen(
                hubs = emptyList(),
                lastHub = null,
                status = "",
                localNetworkBlocked = false,
                onPick = {},
                onRetry = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99n-tv-hub-waiting", device = TV, group = "translate")
    @Composable
    fun Preview99nTvHubWaiting() {
        HomeTvTheme {
            TvHubScreen(
                snapshot = null,
                status = "",
                onOpenDevice = {},
                onDisconnect = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99o-tv-device-lock", device = TV, group = "translate")
    @Composable
    fun Preview99oTvDeviceLock() {
        HomeTvTheme {
            TvDeviceScreen(
                snapshot = translateRichDeviceSnapshot,
                nodeId = 3002L,
                onNavigateBack = {},
                onCommand = { _, _, _, _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99p-tv-device-unlock", device = TV, group = "translate")
    @Composable
    fun Preview99pTvDeviceUnlock() {
        HomeTvTheme {
            TvDeviceScreen(
                snapshot = translateRichDeviceSnapshot,
                nodeId = 3001L,
                onNavigateBack = {},
                onCommand = { _, _, _, _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99q-commission-code-hint", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99qCommissionCodeHint() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.matter_code_title),
                onNavigateBack = {},
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(R.string.matter_code_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = "",
                        onValueChange = {},
                        placeholder = { Text(stringResource(R.string.matter_code_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
