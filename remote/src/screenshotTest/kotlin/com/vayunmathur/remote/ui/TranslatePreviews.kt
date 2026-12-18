package com.vayunmathur.remote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.ConnectionStatus
import com.vayunmathur.remote.domain.InputMode
import com.vayunmathur.remote.domain.PairingPhase
import com.vayunmathur.remote.domain.PairingUiState
import com.vayunmathur.remote.domain.SavedTv
import com.vayunmathur.remote.domain.TvImeState
import com.vayunmathur.remote.domain.TvSessionState
import com.vayunmathur.remote.domain.TvVolumeState
import com.vayunmathur.remote.platform.DeviceListUiState
import com.vayunmathur.remote.platform.RemoteScreenUiState
import com.vayunmathur.remote.ui.dialogs.AppsDialog
import com.vayunmathur.remote.ui.dialogs.ForgetDeviceDialog
import com.vayunmathur.remote.ui.dialogs.KeyboardDialog
import com.vayunmathur.remote.ui.dialogs.ManualAddDialog
import com.vayunmathur.remote.ui.dialogs.PairTvDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_TS = 1_786_500_000_000L

private val sampleTv =
    SavedTv(
        id = "192.168.1.42:6466",
        name = "Living Room TV",
        host = "192.168.1.42",
        port = 6466,
        certSha256Hex = "b".repeat(64),
        lastConnectedAtMs = FIXED_TS,
    )

/** Translation-context screenshots covering every Route leaf, non-store state, and feedback string. */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "10-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview10Loading() {
        DynamicTheme(darkTheme = true) { RemoteLoadingScreen() }
    }

    @PreviewTest
    @Preview(name = "11-pair-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview11PairDialog() {
        DynamicTheme(darkTheme = true) {
            PairTvDialog(
                state =
                    PairingUiState(
                        host = "192.168.1.42",
                        name = "Living Room TV",
                        phase = PairingPhase.AWAITING_CODE,
                    ),
                onSubmitCode = {},
                onRetry = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "12-manual-add-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview12ManualAddDialog() {
        DynamicTheme(darkTheme = true) {
            ManualAddDialog(onContinue = { _, _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "13-keyboard-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview13KeyboardDialog() {
        DynamicTheme(darkTheme = true) {
            KeyboardDialog(
                imeState = TvImeState(imeCounter = 1, fieldCounter = 1, fieldLabel = "Search"),
                onSendText = {},
                onSendKey = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "14-apps-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview14AppsDialog() {
        DynamicTheme(darkTheme = true) {
            AppsDialog(onLaunchApp = { _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "15-forget-device-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview15ForgetDeviceDialog() {
        DynamicTheme(darkTheme = true) {
            ForgetDeviceDialog(tvName = "Living Room TV", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "16-empty-list", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview16EmptyList() {
        DynamicTheme(darkTheme = true) {
            DeviceListScreen(
                state = DeviceListUiState(isScanning = false),
                onRefresh = {},
                onRequestLocalNetwork = {},
                onOpenSavedTv = {},
                onPairDiscovered = {},
                onAddManual = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "17-scanning-list", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview17ScanningList() {
        DynamicTheme(darkTheme = true) {
            DeviceListScreen(
                state = DeviceListUiState(isScanning = true),
                onRefresh = {},
                onRequestLocalNetwork = {},
                onOpenSavedTv = {},
                onPairDiscovered = {},
                onAddManual = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "18-local-network-blocked", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview18LocalNetworkBlocked() {
        DynamicTheme(darkTheme = true) {
            DeviceListScreen(
                state = DeviceListUiState(localNetworkBlocked = true),
                onRefresh = {},
                onRequestLocalNetwork = {},
                onOpenSavedTv = {},
                onPairDiscovered = {},
                onAddManual = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "20-remote-missing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview20RemoteMissing() {
        DynamicTheme(darkTheme = true) {
            RemoteScreen(
                state = RemoteScreenUiState(tv = null),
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
    @Preview(name = "21-remote-standby-muted", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview21RemoteStandbyMuted() {
        DynamicTheme(darkTheme = true) {
            RemoteScreen(
                state =
                    RemoteScreenUiState(
                        tv = sampleTv,
                        session =
                            TvSessionState(
                                deviceId = sampleTv.id,
                                status = ConnectionStatus.CONNECTED,
                                poweredOn = false,
                                volume = TvVolumeState(level = 0, max = 25, muted = true, known = true),
                            ),
                        inputMode = InputMode.DPAD,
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

    @PreviewTest
    @Preview(name = "22-remote-repair-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview22RemoteRepairStates() {
        DynamicTheme(darkTheme = true) {
            RemoteScreen(
                state =
                    RemoteScreenUiState(
                        tv = sampleTv,
                        session = TvSessionState(deviceId = sampleTv.id, status = ConnectionStatus.CERT_MISMATCH),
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
    @Preview(name = "23-remote-disconnected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview23RemoteDisconnected() {
        DynamicTheme(darkTheme = true) {
            RemoteScreen(
                state =
                    RemoteScreenUiState(
                        tv = sampleTv,
                        session = TvSessionState(deviceId = sampleTv.id, status = ConnectionStatus.DISCONNECTED),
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
    @Preview(name = "24-pair-failed-and-keyboard-fallback", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview24PairFailed() {
        DynamicTheme(darkTheme = true) {
            PairTvDialog(
                state =
                    PairingUiState(
                        host = "192.168.1.42",
                        name = "Living Room TV",
                        phase = PairingPhase.FAILED,
                        errorDetail = "Connection refused",
                    ),
                onSubmitCode = {},
                onRetry = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "25-keyboard-fallback", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview25KeyboardFallback() {
        DynamicTheme(darkTheme = true) {
            KeyboardDialog(
                imeState = TvImeState(),
                onSendText = {},
                onSendKey = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "26-transient-messages", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview26TransientMessages() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.padding(Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    Text(stringResource(R.string.status_connected))
                    Text(stringResource(R.string.status_connecting))
                    Text(stringResource(R.string.status_reconnecting))
                    Text(stringResource(R.string.status_pairing_required))
                    Text(stringResource(R.string.pair_status_connecting))
                    Text(stringResource(R.string.pair_status_verifying))
                    Text(stringResource(R.string.pair_code_placeholder))
                    Text(stringResource(R.string.pair_code_invalid))
                    Text(stringResource(R.string.pair_error_bad_code))
                    Text(stringResource(R.string.manual_host_placeholder))
                    Text(stringResource(R.string.manual_error_invalid_host))
                    Text(stringResource(R.string.manual_error_invalid_port))
                    Text(stringResource(R.string.apps_custom_placeholder))
                    Text(stringResource(R.string.msg_paired, "Living Room TV"))
                    Text(stringResource(R.string.msg_tv_forgotten, "Living Room TV"))
                    Text(stringResource(R.string.msg_text_sent))
                    Text(stringResource(R.string.msg_app_launched, "YouTube"))
                }
            }
        }
    }
}
