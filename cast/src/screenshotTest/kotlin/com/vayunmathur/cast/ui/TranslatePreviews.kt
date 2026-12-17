package com.vayunmathur.cast.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.cast.R
import com.vayunmathur.cast.domain.CastDevice
import com.vayunmathur.cast.platform.CastActions
import com.vayunmathur.cast.platform.CastConnection
import com.vayunmathur.cast.platform.CastUiState
import com.vayunmathur.cast.platform.MirrorPhase
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private val LivingRoomTv = CastDevice(
    id = "3f1a9c",
    friendlyName = "Living Room TV",
    host = "192.168.1.42",
    port = 41_337,
    protocolVersion = 1,
)

private val Receivers = listOf(
    LivingRoomTv,
    CastDevice(
        id = "8b2d41",
        friendlyName = "Bedroom TV",
        host = "192.168.1.51",
        port = 38_211,
        protocolVersion = 1,
    ),
)

/**
 * Non-store screenshot previews (`group = "translate"`) providing red-box
 * translation context in `metadata_data/photos/cast/strings.json` for empty,
 * error, pairing, mirroring, picker, and dialog UI states.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "900-searching", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview900Searching() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(devices = emptyList(), isScanning = true),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "901-no-devices", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview901NoDevices() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(devices = emptyList(), isScanning = false),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "902-local-network-blocked", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview902LocalNetworkBlocked() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(localNetworkBlocked = true),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "903-connecting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview903Connecting() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connecting,
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "904-pair-attempts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview904PairAttempts() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.AwaitingCode,
                    pairAttemptsLeft = 2,
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "905-pair-new-code", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview905PairNewCode() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.AwaitingCode,
                    pairCodeChanged = true,
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "906-connect-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview906ConnectFailed() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Failed,
                    failure = stringResource(R.string.cast_connect_failed, LivingRoomTv.friendlyName),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "907-pair-rejected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview907PairRejected() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Failed,
                    failure = stringResource(R.string.cast_pair_rejected),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "908-connect-lost", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview908ConnectLost() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Failed,
                    failure = stringResource(R.string.cast_connect_lost),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "909-version-mismatch", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview909VersionMismatch() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Failed,
                    failure = stringResource(R.string.cast_version_mismatch),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "910-protocol-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview910ProtocolError() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Failed,
                    failure = null,
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "911-mirror-starting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview911MirrorStarting() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Negotiating,
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "912-audio-degraded", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview912AudioDegraded() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Mirroring,
                    audioDegraded = true,
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "913-video-degraded", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview913VideoDegraded() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Mirroring,
                    videoDegraded = true,
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "914-mirror-negotiation-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview914MirrorNegotiationFailed() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_negotiation_failed),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "915-mirror-udp-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview915MirrorUdpFailed() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_udp_failed),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "916-mirror-no-encoder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview916MirrorNoEncoder() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_no_encoder),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "917-mirror-tv-no-audio", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview917MirrorTvNoAudio() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_tv_no_audio),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "918-mirror-receiver-gone", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview918MirrorReceiverGone() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_receiver_gone),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "919-mirror-phone-no-codec", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview919MirrorPhoneNoCodec() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_phone_no_codec, "AV1, H.265 or H.264"),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "920-mirror-tv-no-codec", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview920MirrorTvNoCodec() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_tv_no_codec, "AV1, H.265 or H.264"),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "921-mirror-no-common-codec", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview921MirrorNoCommonCodec() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_no_common_codec, "H.265", "AV1"),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "922-mirror-codec-demoted", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview922MirrorCodecDemoted() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_codec_demoted, "H.265"),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "923-mirror-codec-config-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview923MirrorCodecConfigFailed() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_codec_config_failed),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "924-mirror-no-video-output", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview924MirrorNoVideoOutput() {
        DynamicTheme(darkTheme = true) {
            CastContent(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.Connected,
                    mirrorPhase = MirrorPhase.Failed,
                    failure = stringResource(R.string.cast_mirror_no_video_output),
                ),
                actions = CastActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "925-mirror-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview925MirrorUnavailable() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                CastContent(
                    state = CastUiState(
                        devices = Receivers,
                        connectedDevice = LivingRoomTv,
                        connection = CastConnection.Connected,
                    ),
                    actions = CastActions.Noop,
                )
                Snackbar(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
                ) {
                    Text(stringResource(R.string.cast_mirror_unavailable))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "926-picker-named", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview926PickerNamed() {
        DynamicTheme(darkTheme = true) {
            CastPickerContent(
                state = CastUiState(devices = Receivers),
                actions = CastActions.Noop,
                appName = "YouPipe",
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "927-picker-generic", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview927PickerGeneric() {
        DynamicTheme(darkTheme = true) {
            CastPickerContent(
                state = CastUiState(devices = Receivers),
                actions = CastActions.Noop,
                appName = "",
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "928-pair-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview928PairDialog() {
        DynamicTheme(darkTheme = true) {
            CastPairDialog(
                state = CastUiState(
                    devices = Receivers,
                    connectedDevice = LivingRoomTv,
                    connection = CastConnection.AwaitingCode,
                    pairAttemptsLeft = 1,
                ),
                actions = CastActions.Noop,
                onDismiss = {},
            )
        }
    }
}
