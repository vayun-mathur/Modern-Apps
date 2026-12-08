package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconTv
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text

/**
 * Phone view of one connected hub: its rooms and devices with live state.
 * Tapping a device opens its controls (Route.Device).
 */
@Composable
fun HubScreen(
    snapshot: HubSnapshotDto?,
    status: String,
    busy: Boolean,
    onNavigateBack: () -> Unit,
    onOpenDevice: (Long) -> Unit,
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
                item(key = "waiting") { Text(stringResource(R.string.hub_waiting)) }
            } else if (snapshot.devices.isEmpty()) {
                item(key = "empty") { Text(stringResource(R.string.hub_no_devices)) }
            } else {
                items(snapshot.devices, key = { it.nodeId }) { device ->
                    val onOff =
                        snapshot.attributes
                            .firstOrNull {
                                it.nodeId == device.nodeId &&
                                    it.clusterId == ClusterId.ON_OFF &&
                                    it.attributeId == OnOffAttribute.ON_OFF
                            }?.value
                    val level =
                        snapshot.attributes
                            .firstOrNull {
                                it.nodeId == device.nodeId &&
                                    it.clusterId == ClusterId.LEVEL_CONTROL &&
                                    it.attributeId == LevelAttribute.CURRENT_LEVEL
                            }?.value
                    val stateLabel =
                        listOfNotNull(
                            onOff?.let { if (it == "true") "On" else "Off" },
                            level?.let { "Level $it" },
                            if (!device.reachable) "Unreachable" else null,
                        ).joinToString(" · ")
                    Card(modifier = Modifier.fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text(device.name) },
                            supportingContent = { if (stateLabel.isNotBlank()) Text(stateLabel) },
                            leadingContent = { IconTv() },
                            trailingContent = {
                                OutlinedButton(onClick = { onOpenDevice(device.nodeId) }) {
                                    Text(stringResource(R.string.hub_open))
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
