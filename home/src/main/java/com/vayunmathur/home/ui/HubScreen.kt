package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text

/**
 * Phone view of one connected hardware Matter hub: hub health, rooms, and
 * paired devices with live attribute readouts.
 */
@Composable
fun HubScreen(
    snapshot: HubSnapshotDto?,
    status: String,
    busy: Boolean,
    onNavigateBack: () -> Unit,
    onOpenDevice: (Long) -> Unit,
    onAddDevice: () -> Unit,
    onDisconnect: () -> Unit,
) {
    AppScaffold(
        title = snapshot?.hubName ?: stringResource(R.string.app_name),
        onNavigateBack = onNavigateBack,
        isRefreshing = busy,
        actions = {
            OutlinedButton(onClick = onDisconnect) { Text(stringResource(R.string.hub_disconnect)) }
        },
    ) { padding ->
        val grouped =
            if (snapshot != null && snapshot.devices.isNotEmpty()) {
                groupDevicesByRoom(snapshot)
            } else {
                emptyList()
            }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (status.isNotBlank()) {
                item(key = "status") {
                    Text(status, color = MaterialTheme.colorScheme.error)
                }
            }
            if (snapshot == null) {
                item(key = "waiting") {
                    Text(
                        stringResource(R.string.hub_waiting),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                snapshot.hubInfo?.let { info ->
                    item(key = "hub-info") {
                        val summary =
                            listOfNotNull(
                                info.wifiSsid.takeIf { it.isNotBlank() },
                                if (info.threadActive && info.threadChannel != null) {
                                    stringResource(
                                        R.string.hub_thread_active,
                                        info.threadChannel!!,
                                        info.threadNetworkName.ifBlank { "Thread" },
                                    )
                                } else {
                                    stringResource(R.string.hub_thread_inactive)
                                },
                                info.firmwareVersion.takeIf { it.isNotBlank() }?.let {
                                    stringResource(R.string.hub_firmware, it)
                                },
                            ).joinToString(" · ")
                        if (summary.isNotBlank()) {
                            Text(
                                text = summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                item(key = "add-device") {
                    Button(
                        onClick = onAddDevice,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        IconAdd()
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.hub_add_device))
                    }
                }
                if (snapshot.devices.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            stringResource(R.string.hub_no_devices),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    grouped.forEachIndexed { groupIndex, (roomName, devices) ->
                        if (roomName != null) {
                            item(key = "room-$groupIndex-$roomName") {
                                Text(
                                    roomName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        items(devices, key = { it.nodeId }) { device ->
                            val stateLabel = deviceSummaryText(snapshot, device)
                            Card(
                                onClick = { onOpenDevice(device.nodeId) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                ListItem(
                                    headlineContent = {
                                        Text(
                                            device.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    supportingContent = {
                                        if (stateLabel.isNotBlank()) {
                                            Text(
                                                stateLabel,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    },
                                    leadingContent = { HomeDeviceIcon(device.deviceType) },
                                    trailingContent = { IconChevronRight() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun groupDevicesByRoom(snapshot: HubSnapshotDto): List<Pair<String?, List<DeviceDto>>> {
    val uniqueDevices = snapshot.devices.distinctBy { it.nodeId }
    val uniqueRooms = snapshot.rooms.distinctBy { it.id }
    if (uniqueRooms.isEmpty()) return listOf(null to uniqueDevices)
    val roomIds = uniqueRooms.map { it.id }.toSet()
    val groups = mutableListOf<Pair<String?, List<DeviceDto>>>()
    uniqueRooms.forEach { room ->
        val members = uniqueDevices.filter { it.roomId == room.id }
        if (members.isNotEmpty()) groups += room.name to members
    }
    val unassigned = uniqueDevices.filter { it.roomId == null || it.roomId !in roomIds }
    if (unassigned.isNotEmpty()) {
        groups += stringResource(R.string.hub_unassigned_room) to unassigned
    }
    return groups
}
