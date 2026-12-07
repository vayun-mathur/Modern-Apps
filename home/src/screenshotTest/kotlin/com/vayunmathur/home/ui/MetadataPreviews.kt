package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.DeviceBackend
import com.vayunmathur.home.domain.HubAttributeState
import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.HubRoom
import com.vayunmathur.home.domain.HubState
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.platform.ClientPhase
import com.vayunmathur.home.platform.HubStatus
import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.EndpointDto
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.RoomDto
import com.vayunmathur.library.ui.DynamicTheme

/** Phone-shaped preview size (same bucket as the other apps). */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** 1920x1080-class TV: 960x540dp at 320dpi. */
private const val TV = "spec:width=960dp,height=540dp,dpi=320"

private val fixtureHub = DiscoveredHub("hub-100001", "TV Hub", "192.168.1.20", 41001)

private val fixtureSnapshot =
    HubSnapshotDto(
        hubId = "hub-100001",
        hubName = "TV Hub",
        rooms = listOf(RoomDto("living-room", "Living room")),
        devices =
            listOf(
                DeviceDto(
                    nodeId = 1L,
                    name = "This TV",
                    roomId = "living-room",
                    endpoints = listOf(EndpointDto(1, listOf(ClusterId.ON_OFF, ClusterId.LEVEL_CONTROL))),
                ),
            ),
        attributes =
            listOf(
                AttributeDto(1L, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "true"),
                AttributeDto(1L, 1, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, "128"),
            ),
    )

private val fixtureHubState =
    HubState(
        rooms = listOf(HubRoom("living-room", "Living room")),
        devices =
            listOf(
                HubDeviceState(
                    nodeId = 1L,
                    name = "This TV",
                    roomId = "living-room",
                    backend = DeviceBackend.TV_SELF,
                    endpoints = mapOf(1 to listOf(ClusterId.ON_OFF, ClusterId.LEVEL_CONTROL)),
                ),
            ),
        attributes =
            listOf(
                HubAttributeState(1L, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "true"),
                HubAttributeState(1L, 1, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, "128"),
            ),
    )

/**
 * Store-listing images for `:home`: the phone picker, hub and device
 * screens, plus the TV hub and TV device screens. All fixtures are fixed
 * literals so renders reproduce from a clean checkout.
 * `./gradlew :home:metadata` copies renders into metadata_data/photos/home/.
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
                onPick = {},
                onRetry = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-hub", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Hub() {
        DynamicTheme(darkTheme = true) {
            HubScreen(
                snapshot = fixtureSnapshot,
                status = "",
                busy = false,
                onNavigateBack = {},
                onOpenDevice = {},
                onDisconnect = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-device", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Device() {
        DynamicTheme(darkTheme = true) {
            DeviceScreen(
                snapshot = fixtureSnapshot,
                nodeId = 1L,
                status = "",
                onNavigateBack = {},
                onCommand = { _, _, _, _, _ -> },
                onOpenCommission = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-commission", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Commission() {
        DynamicTheme(darkTheme = true) {
            CommissionScreen(
                snapshot =
                    fixtureSnapshot.copy(
                        devices =
                            fixtureSnapshot.devices +
                                DeviceDto(
                                    nodeId = 1_003_840L,
                                    name = "Matter device",
                                    endpoints = emptyList(),
                                    backend = "MATTER_NODE",
                                    commissioningState = "DISCOVERED",
                                    vendorId = 0xFFF1,
                                    productId = 0x8000,
                                    deviceType = 256,
                                ),
                    ),
                nodeId = 1_003_840L,
                status = "",
                busy = false,
                onNavigateBack = {},
                onCommission = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "1-tv-home", device = TV, group = "tv")
    @Composable
    fun Preview1TvHome() {
        HomeTvTheme {
            TvHubScreen(
                status =
                    HubStatus(
                        running = true,
                        hubName = "TV Hub",
                        addressLabel = "Port 41001",
                        connectedPhones = 1,
                    ),
                state = fixtureHubState,
                onOpenDevice = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-tv-commission", device = TV, group = "tv")
    @Composable
    fun Preview3TvCommission() {
        HomeTvTheme {
            TvCommissionScreen(
                state =
                    fixtureHubState.copy(
                        devices =
                            fixtureHubState.devices +
                                HubDeviceState(
                                    nodeId = 1_003_840L,
                                    name = "Matter device",
                                    backend = DeviceBackend.MATTER_NODE,
                                    vendorId = 0xFFF1,
                                    productId = 0x8000,
                                    deviceType = 256,
                                    commissioningState = CommissioningState.DISCOVERED,
                                ),
                    ),
                nodeId = 1_003_840L,
                matterDetail = "",
                onNavigateBack = {},
                onCommission = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-tv-device", device = TV, group = "tv")
    @Composable
    fun Preview2TvDevice() {
        HomeTvTheme {
            TvDeviceScreen(
                state = fixtureHubState,
                nodeId = 1L,
                onNavigateBack = {},
                onCommand = { _, _, _, _, _ -> },
            )
        }
    }
}
