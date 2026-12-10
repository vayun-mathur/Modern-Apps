package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.vayunmathur.home.R
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvGrid
import com.vayunmathur.library.tv.TvInfoCard
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.tvFullWidth
import com.vayunmathur.library.tv.tvGridHeader

/** TV client view of one connected hardware Matter hub: D-pad device grid. */
@Composable
fun TvHubScreen(
    snapshot: HubSnapshotDto?,
    status: String,
    onOpenDevice: (Long) -> Unit,
    onDisconnect: () -> Unit,
) {
    val devices = snapshot?.devices.orEmpty().distinctBy { it.nodeId }
    val focusRequester = remember { FocusRequester() }
    TvInitialFocus(focusRequester, key = devices.size)
    val devicesTitle = snapshot?.hubName ?: stringResource(R.string.tv_devices)
    val waitingText = stringResource(R.string.hub_waiting)
    val noDevicesText = stringResource(R.string.hub_no_devices)
    val disconnectLabel = stringResource(R.string.tv_disconnect)
    TvGrid(columns = 3) {
        if (status.isNotBlank()) {
            tvFullWidth(key = "status") {
                Text(text = status, modifier = Modifier.padding(bottom = 8.dp))
            }
        }
        tvGridHeader(key = "devices", title = devicesTitle, first = true)
        if (snapshot == null) {
            tvFullWidth(key = "waiting") { Text(waitingText) }
        } else if (devices.isEmpty()) {
            tvFullWidth(key = "empty") { Text(noDevicesText) }
        } else {
            devices.forEachIndexed { index, device ->
                item(key = device.nodeId) {
                    val roomName = snapshot.rooms.firstOrNull { it.id == device.roomId }?.name
                    val summary = deviceSummaryText(snapshot, device)
                    val detail = listOfNotNull(roomName, summary.ifBlank { null }).joinToString(" · ")
                    TvInfoCard(
                        title = device.name,
                        subtitle = detail.ifBlank { null },
                        onClick = { onOpenDevice(device.nodeId) },
                        leading = { HomeDeviceIcon(device.deviceType) },
                        modifier = if (index == 0) Modifier.focusRequester(focusRequester) else Modifier,
                    )
                }
            }
        }
        tvFullWidth(key = "disconnect") {
            TvButton(
                text = disconnectLabel,
                onClick = onDisconnect,
                modifier = if (devices.isEmpty()) Modifier.focusRequester(focusRequester) else Modifier,
            )
        }
    }
}
