package com.vayunmathur.share.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.share.R
import com.vayunmathur.share.platform.SendUiState
import com.vayunmathur.share.platform.ShareActions
import com.vayunmathur.library.ui.R as UiR

private const val TAG = "ShareSendContent"

@Composable
fun ShareSendContent(
    uiState: SendUiState,
    actions: ShareActions,
    modifier: Modifier = Modifier,
) {
    val noFilePickerMessage = stringResource(R.string.share_no_file_picker)
    val pickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) actions.setOutgoingUris(uris)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            OutgoingFilesCard(
                uris = uiState.outgoingUris,
                displayNames = uiState.outgoingDisplayNames,
                onPickFiles = {
                    // A build without DocumentsUI has no handler for the picker.
                    try {
                        pickerLauncher.launch(arrayOf("*/*"))
                    } catch (e: ActivityNotFoundException) {
                        Log.status(TAG, "no document picker available", e)
                        AppMessages.show(noFilePickerMessage)
                    }
                },
                onClear = actions::clearOutgoing,
            )
        }
        if (uiState.activeConnection != null) {
            item {
                val conn = uiState.activeConnection
                TransferCardHost(conn = conn, onDisconnect = { actions.disconnect(conn) })
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.share_nearby_devices),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .weight(1f)
                            .semantics { heading() },
                )
                if (uiState.isScanning) {
                    Button(onClick = actions::stopScan) { Text(stringResource(UiR.string.stop)) }
                } else {
                    OutlinedButton(onClick = actions::startScan) { Text(stringResource(R.string.share_scan)) }
                }
            }
        }
        if (uiState.isScanning && uiState.discoveredDevices.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.share_scanning),
                        modifier =
                            Modifier
                                .padding(16.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (uiState.discoveredDevices.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.share_no_devices),
                        modifier =
                            Modifier
                                .padding(16.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(uiState.discoveredDevices, key = { it.endpointId }) { device ->
                DeviceRow(
                    device = device,
                    onTap = { actions.connectToDevice(device) },
                )
            }
        }
    }
}
