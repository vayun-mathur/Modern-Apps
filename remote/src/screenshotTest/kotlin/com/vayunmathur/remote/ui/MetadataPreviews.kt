package com.vayunmathur.remote.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.remote.domain.ConnectionStatus
import com.vayunmathur.remote.domain.DiscoveredTv
import com.vayunmathur.remote.domain.InputMode
import com.vayunmathur.remote.domain.SavedTv
import com.vayunmathur.remote.domain.TvImeState
import com.vayunmathur.remote.domain.TvSessionState
import com.vayunmathur.remote.domain.TvVolumeState
import com.vayunmathur.remote.platform.DeviceListUiState
import com.vayunmathur.remote.platform.RemoteScreenUiState

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_TS = 1_786_500_000_000L

private val livingRoomTv =
    SavedTv(
        id = "192.168.1.42:6466",
        name = "Living Room TV",
        host = "192.168.1.42",
        port = 6466,
        certSha256Hex = "a".repeat(64),
        lastConnectedAtMs = FIXED_TS,
    )

private val bedroomTv =
    DiscoveredTv(
        instanceName = "Bedroom Google TV",
        displayName = "Bedroom Google TV",
        host = "192.168.1.57",
        port = 6466,
    )

private val activeSession =
    TvSessionState(
        deviceId = livingRoomTv.id,
        status = ConnectionStatus.CONNECTED,
        poweredOn = true,
        volume = TvVolumeState(level = 14, max = 25, muted = false, known = true),
        activeAppPackage = "com.google.android.youtube.tv",
        ime = TvImeState(imeCounter = 1, fieldCounter = 1, fieldLabel = "Search"),
    )

/** Deterministic phone store-listing screenshots for `:remote`. */
class MetadataPreviews {
    @PreviewTest
    @Preview(name = "1-device-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1DeviceList() {
        DynamicTheme(darkTheme = true) {
            DeviceListScreen(
                state =
                    DeviceListUiState(
                        savedTvs = listOf(livingRoomTv),
                        nearbyUnpairedTvs = listOf(bedroomTv),
                        isScanning = false,
                    ),
                onRefresh = {},
                onRequestLocalNetwork = {},
                onOpenSavedTv = {},
                onPairDiscovered = {},
                onAddManual = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-remote-dpad", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2RemoteDpad() {
        DynamicTheme(darkTheme = true) {
            RemoteScreen(
                state =
                    RemoteScreenUiState(
                        tv = livingRoomTv,
                        session = activeSession,
                        inputMode = InputMode.DPAD,
                        hardwareVolumeKeys = true,
                    ),
                onNavigateBack = {},
                onReconnect = {},
                onRepair = {},
                onSendKey = { _, _ -> },
                onSelectInputMode = {},
                onToggleHardwareVolume = {},
                onOpenKeyboard = {},
                onOpenApps = {},
                onOpenForget = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-remote-touchpad", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3RemoteTouchpad() {
        DynamicTheme(darkTheme = true) {
            RemoteScreen(
                state =
                    RemoteScreenUiState(
                        tv = livingRoomTv,
                        session = activeSession.copy(ime = TvImeState(keyboardRequested = true)),
                        inputMode = InputMode.TOUCHPAD,
                        hardwareVolumeKeys = false,
                    ),
                onNavigateBack = {},
                onReconnect = {},
                onRepair = {},
                onSendKey = { _, _ -> },
                onSelectInputMode = {},
                onToggleHardwareVolume = {},
                onOpenKeyboard = {},
                onOpenApps = {},
                onOpenForget = {},
            )
        }
    }
}
