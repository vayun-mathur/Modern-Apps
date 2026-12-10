package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.home.domain.AutomationActionKind
import com.vayunmathur.home.domain.AutomationRule
import com.vayunmathur.home.domain.AutomationTrigger
import com.vayunmathur.home.domain.HomeNetwork
import com.vayunmathur.home.network.BleHubCandidate
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.platform.ClientPhase
import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.ColorAttribute
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.EndpointDto
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HubInfoDto
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.MatterDeviceType
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.RoomDto
import com.vayunmathur.home.protocol.TemperatureAttribute
import com.vayunmathur.library.ui.DynamicTheme

/** Phone-shaped preview size (same bucket as the other apps). */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** 1920x1080-class TV: 960x540dp at 320dpi. */
private const val TV = "spec:width=960dp,height=540dp,dpi=320"

private val fixtureHub =
    DiscoveredHub(
        hubId = "hub-rw612-01",
        name = "Matter Hub",
        host = "192.168.1.42",
        port = HomeContract.DEFAULT_PORT,
    )

private val fixtureSnapshot =
    HubSnapshotDto(
        hubId = "hub-rw612-01",
        hubName = "Matter Hub",
        rooms = listOf(RoomDto("living-room", "Living room")),
        devices =
            listOf(
                DeviceDto(
                    nodeId = 1001L,
                    name = "Floor Lamp",
                    roomId = "living-room",
                    endpoints =
                        listOf(
                            EndpointDto(
                                1,
                                listOf(ClusterId.ON_OFF, ClusterId.LEVEL_CONTROL, ClusterId.COLOR_CONTROL),
                            ),
                        ),
                    deviceType = MatterDeviceType.COLOR_TEMP_LIGHT,
                ),
                DeviceDto(
                    nodeId = 1002L,
                    name = "Climate Sensor",
                    roomId = "living-room",
                    endpoints = listOf(EndpointDto(1, listOf(ClusterId.TEMPERATURE_MEASUREMENT))),
                    deviceType = MatterDeviceType.TEMPERATURE_SENSOR,
                ),
            ),
        attributes =
            listOf(
                AttributeDto(1001L, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "true"),
                AttributeDto(1001L, 1, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, "180"),
                AttributeDto(1001L, 1, ClusterId.COLOR_CONTROL, ColorAttribute.COLOR_TEMPERATURE_MIREDS, "320"),
                AttributeDto(1002L, 1, ClusterId.TEMPERATURE_MEASUREMENT, TemperatureAttribute.MEASURED_VALUE, "2150"),
            ),
        hubInfo =
            HubInfoDto(
                firmwareVersion = "0.1.0",
                wifiSsid = "HomeWiFi",
                threadActive = true,
                threadChannel = 15,
                threadNetworkName = "MA-Thread",
            ),
    )

/**
 * Store-listing and RouteScreenshotCoverage previews for `:home` covering
 * every phone and TV client route with deterministic fixtures.
 */
class MetadataPreviews {
    @PreviewTest
    @Preview(name = "1-hubs", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Hubs() {
        DynamicTheme(darkTheme = true) {
            HubPickerScreen(
                hubs = listOf(fixtureHub),
                lastHub = null,
                phase = ClientPhase.SEARCHING,
                status = "",
                localNetworkBlocked = false,
                onPick = {},
                onRetry = {},
                onSetupNewHub = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-hub-setup", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2HubSetup() {
        DynamicTheme(darkTheme = true) {
            HubSetupScreen(
                candidates = listOf(BleHubCandidate("AA:BB:CC:DD:EE:01", "MA-Hub-EE01", -52)),
                scanning = false,
                provisionStatus = null,
                bluetoothReady = true,
                onNavigateBack = {},
                onStartScan = {},
                onStopScan = {},
                onProvision = { _, _, _, _ -> },
                onOpenProvisionedHub = { _, _, _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-hub", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Hub() {
        DynamicTheme(darkTheme = true) {
            HubScreen(
                snapshot = fixtureSnapshot,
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
    @Preview(name = "4-device", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Device() {
        DynamicTheme(darkTheme = true) {
            DeviceScreen(
                snapshot = fixtureSnapshot,
                nodeId = 1001L,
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
    @Preview(name = "5-commission", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Commission() {
        DynamicTheme(darkTheme = true) {
            CommissionScreen(
                snapshot = fixtureSnapshot,
                nodeId = null,
                status = "",
                busy = false,
                onNavigateBack = {},
                onCommissionNode = { _, _ -> },
                onCommissionPayload = { _, _, _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-automations", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Automations() {
        DynamicTheme(darkTheme = true) {
            AutomationsScreen(
                enabled = true,
                homeNetworks = listOf(HomeNetwork(ssid = "HomeWiFi", bssid = "aa:bb:cc:dd:ee:ff")),
                rules =
                    listOf(
                        AutomationRule(
                            id = "fixture-1",
                            name = "Welcome lights",
                            trigger = AutomationTrigger.ARRIVE_HOME,
                            actionKind = AutomationActionKind.NOTIFICATION,
                            text = "Arrived home",
                        ),
                    ),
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
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-automation-editor", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7AutomationEditor() {
        DynamicTheme(darkTheme = true) {
            AutomationEditorScreen(
                existing = null,
                snapshot = fixtureSnapshot,
                onNavigateBack = {},
                onSave = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8Loading() {
        DynamicTheme(darkTheme = true) {
            HomeLoadingScreen()
        }
    }

    @PreviewTest
    @Preview(name = "1-tv-hubs", device = TV, group = "tv")
    @Composable
    fun Preview1TvHubs() {
        HomeTvTheme {
            TvHubPickerScreen(
                hubs = listOf(fixtureHub),
                lastHub = null,
                status = "",
                localNetworkBlocked = false,
                onPick = {},
                onRetry = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-tv-hub", device = TV, group = "tv")
    @Composable
    fun Preview2TvHub() {
        HomeTvTheme {
            TvHubScreen(
                snapshot = fixtureSnapshot,
                status = "",
                onOpenDevice = {},
                onDisconnect = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-tv-device", device = TV, group = "tv")
    @Composable
    fun Preview3TvDevice() {
        HomeTvTheme {
            TvDeviceScreen(
                snapshot = fixtureSnapshot,
                nodeId = 1001L,
                onNavigateBack = {},
                onCommand = { _, _, _, _, _ -> },
            )
        }
    }
}
