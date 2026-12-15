package com.vayunmathur.share.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.share.R
import com.vayunmathur.share.platform.SendUiState
import com.vayunmathur.share.platform.ShareActions

/**
 * Stateless body of the share-sheet popup: heading, outgoing file summary,
 * and either the active transfer, the permission prompt, or the nearby-device list.
 */
@Composable
fun SharePopupBody(
    uiState: SendUiState,
    actions: ShareActions,
    permissionsDenied: Boolean,
    modifier: Modifier = Modifier,
    onRequestPermissions: () -> Unit = {},
) {
    Column(
        modifier = modifier
            .widthIn(max = DesktopContentMaxWidth)
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.share_popup_title),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                OutgoingFilesSummary(uiState.outgoingDisplayNames, uiState.outgoingUris.size)
            }
            val connection = uiState.activeConnection
            when {
                // A live transfer replaces the device list: the choice has been made, and
                // the sheet stays up until dismissed so the result is readable.
                connection != null -> item {
                    TransferCardHost(
                        conn = connection,
                        onDisconnect = { actions.disconnect(connection) },
                    )
                }
                permissionsDenied -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.share_popup_permission_needed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        Button(onClick = onRequestPermissions) {
                            Text(stringResource(R.string.permission_grant))
                        }
                    }
                }
                else -> {
                    if (uiState.isScanning) {
                        item { ScanningRow() }
                    }
                    items(uiState.discoveredDevices, key = { it.endpointId }) { device ->
                        DeviceRow(device = device, onTap = { actions.connectToDevice(device) })
                    }
                    if (!uiState.isScanning && uiState.discoveredDevices.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.share_no_devices),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }
            }
        }
    }
}
