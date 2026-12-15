package com.vayunmathur.share.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.share.R
import com.vayunmathur.share.domain.protocol.ShareState
import com.vayunmathur.share.platform.SendUiState
import com.vayunmathur.share.platform.ShareActions
import com.vayunmathur.share.platform.discovery.DiscoverySource
import com.vayunmathur.share.platform.discovery.NearbyDevice

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private const val AIRDROP_PEER_NAME = "Alex's MacBook Air"

private val AirDropPeers = listOf(
    NearbyDevice(
        endpointId = "AD01",
        endpointName = AIRDROP_PEER_NAME,
        host = "192.168.1.44",
        port = 49152,
        source = DiscoverySource.AirDrop,
    ),
    NearbyDevice(
        endpointId = "K7QP",
        endpointName = "Vayun's Pixel 7 Pro",
        host = "192.168.1.24",
        port = 39184,
        source = DiscoverySource.Both,
    ),
)

private val ManyFiles = listOf(
    "content://media/external/images/media/2001".toUri(),
    "content://media/external/images/media/2002".toUri(),
    "content://media/external/images/media/2003".toUri(),
    "content://media/external/images/media/2004".toUri(),
    "content://media/external/images/media/2005".toUri(),
    "content://media/external/images/media/2006".toUri(),
    "content://media/external/images/media/2007".toUri(),
)

private val ManyNames = listOf(
    "holiday_01.jpg",
    "holiday_02.jpg",
    "holiday_03.jpg",
    "holiday_04.jpg",
    "holiday_05.jpg",
    "itinerary.pdf",
    "boarding_pass.pdf",
)

private val SampleFiles = ManyFiles.take(2)
private val SampleNames = listOf("holiday_01.jpg", "itinerary.pdf")

/**
 * Translator-only screenshots (`group = "translate"`) covering non-store UI states:
 * empty file selection, overflow file summary, AirDrop discovery, extra transfer states,
 * the share-sheet permission prompt, and in-app snackbar messages.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-empty-scanning", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyScanning() {
        SendScreen(
            uiState = SendUiState(isScanning = true),
            isRefreshing = true,
        )
    }

    @PreviewTest
    @Preview(name = "91-many-files-airdrop", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ManyFilesAirDrop() {
        SendScreen(
            uiState = SendUiState(
                discoveredDevices = AirDropPeers,
                isScanning = false,
                outgoingUris = ManyFiles,
                outgoingDisplayNames = ManyNames,
            ),
        )
    }

    @PreviewTest
    @Preview(name = "92-transfer-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92TransferStates() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TransferCard(
                        endpoint = "Vayun's Pixel 7 Pro",
                        state = ShareState.Handshaking,
                        bytesSent = 0,
                        error = null,
                        onDisconnect = {},
                    )
                    TransferCard(
                        endpoint = "Galaxy S24",
                        state = ShareState.Failed,
                        bytesSent = 0,
                        error = null,
                        onDisconnect = {},
                    )
                    TransferCard(
                        endpoint = "ThinkPad X1",
                        state = ShareState.Unknown,
                        bytesSent = 0,
                        error = null,
                        onDisconnect = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-popup-permissions", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93PopupPermissions() {
        DynamicTheme(darkTheme = true) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(445.dp),
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 1.dp,
                ) {
                    SharePopupBody(
                        uiState = SendUiState(
                            outgoingUris = ManyFiles.take(5),
                            outgoingDisplayNames = ManyNames.take(5),
                        ),
                        actions = ShareActions.Noop,
                        permissionsDenied = true,
                        modifier = Modifier.padding(top = 24.dp),
                        onRequestPermissions = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-snackbar-nothing-selected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94SnackbarNothingSelected() {
        SendScreen(
            uiState = SendUiState(discoveredDevices = AirDropPeers),
            snackbarMessage = stringResource(R.string.share_nothing_selected),
        )
    }

    @PreviewTest
    @Preview(name = "95-snackbar-no-file-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95SnackbarNoFilePicker() {
        SendScreen(
            uiState = SendUiState(),
            snackbarMessage = stringResource(R.string.share_no_file_picker),
        )
    }

    @PreviewTest
    @Preview(name = "96-snackbar-airdrop-waiting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SnackbarAirDropWaiting() {
        SendScreen(
            uiState = SendUiState(
                discoveredDevices = AirDropPeers,
                outgoingUris = SampleFiles,
                outgoingDisplayNames = SampleNames,
            ),
            snackbarMessage = stringResource(R.string.share_airdrop_waiting, AIRDROP_PEER_NAME),
        )
    }

    @PreviewTest
    @Preview(name = "97-snackbar-airdrop-sent", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97SnackbarAirDropSent() {
        SendScreen(
            uiState = SendUiState(
                discoveredDevices = AirDropPeers,
                outgoingUris = SampleFiles,
                outgoingDisplayNames = SampleNames,
            ),
            snackbarMessage = stringResource(R.string.share_airdrop_sent, AIRDROP_PEER_NAME),
        )
    }

    @PreviewTest
    @Preview(name = "98-snackbar-airdrop-declined", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SnackbarAirDropDeclined() {
        SendScreen(
            uiState = SendUiState(
                discoveredDevices = AirDropPeers,
                outgoingUris = SampleFiles,
                outgoingDisplayNames = SampleNames,
            ),
            snackbarMessage = stringResource(R.string.share_airdrop_declined, AIRDROP_PEER_NAME),
        )
    }

    @PreviewTest
    @Preview(name = "99-snackbar-airdrop-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99SnackbarAirDropFailed() {
        SendScreen(
            uiState = SendUiState(
                discoveredDevices = AirDropPeers,
                outgoingUris = SampleFiles,
                outgoingDisplayNames = SampleNames,
            ),
            snackbarMessage = stringResource(R.string.share_airdrop_failed, "connection timed out"),
        )
    }

    @Composable
    private fun SendScreen(
        uiState: SendUiState,
        isRefreshing: Boolean = false,
        snackbarMessage: String? = null,
    ) {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.app_name),
                isRefreshing = isRefreshing,
                onRefresh = {},
                snackbarHost = {
                    if (snackbarMessage != null) {
                        PreviewSnackbar(snackbarMessage)
                    }
                },
            ) { padding ->
                ShareSendContent(
                    uiState = uiState,
                    actions = ShareActions.Noop,
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @Composable
    private fun PreviewSnackbar(message: String) {
        Surface(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(4.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }
    }
}
