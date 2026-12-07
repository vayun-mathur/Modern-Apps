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
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.DeviceBackend
import com.vayunmathur.home.domain.HubState
import com.vayunmathur.home.platform.HubStatus
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.library.tv.TvGrid
import com.vayunmathur.library.tv.TvInfoCard
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.tvFullWidth
import com.vayunmathur.library.tv.tvGridHeader
import com.vayunmathur.library.ui.IconTv

/**
 * TV hub home: hub status and the rooms/devices grid.
 *
 * D-pad first: the first device card takes initial focus, and every card
 * opens that device's controls (Route.TvDevice). Status text is functional
 * only: whether the hub serves, where, and how many phones are connected.
 */
@Composable
fun TvHubScreen(
    status: HubStatus,
    state: HubState,
    onOpenDevice: (Long) -> Unit,
    onOpenMatter: (Long) -> Unit = onOpenDevice,
) {
    val focusRequester = remember { FocusRequester() }
    TvInitialFocus(focusRequester, key = state.devices.size)
    val devicesTitle = stringResource(R.string.tv_devices)
    val noDevicesText = stringResource(R.string.hub_no_devices)
    TvGrid(columns = 3) {
        tvFullWidth(key = "status") {
            Text(
                text = hubStatusText(status),
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        tvGridHeader(key = "devices", title = devicesTitle, first = true)
        if (state.devices.isEmpty()) {
            tvFullWidth(key = "empty") { Text(noDevicesText) }
        }
        state.devices.forEachIndexed { index, device ->
            item(key = device.nodeId) {
                val onOff =
                    state.attributes
                        .firstOrNull {
                            it.nodeId == device.nodeId &&
                                it.clusterId == ClusterId.ON_OFF &&
                                it.attributeId == OnOffAttribute.ON_OFF
                        }?.value
                val level =
                    state.attributes
                        .firstOrNull {
                            it.nodeId == device.nodeId &&
                                it.clusterId == ClusterId.LEVEL_CONTROL &&
                                it.attributeId == LevelAttribute.CURRENT_LEVEL
                        }?.value
                val detail =
                    listOfNotNull(
                        state.rooms.firstOrNull { it.id == device.roomId }?.name,
                        if (device.backend == DeviceBackend.MATTER_NODE) {
                            matterStateText(device.commissioningState)
                        } else {
                            null
                        },
                        onOff?.let { if (it == "true") "On" else "Off" },
                        level?.let { "Level $it" },
                    ).joinToString(" · ")
                TvInfoCard(
                    title = device.name,
                    subtitle = detail.ifBlank { null },
                    onClick = {
                        if (device.backend == DeviceBackend.MATTER_NODE &&
                            device.commissioningState != CommissioningState.OPERATIONAL
                        ) {
                            onOpenMatter(device.nodeId)
                        } else {
                            onOpenDevice(device.nodeId)
                        }
                    },
                    leading = { IconTv() },
                    modifier = if (index == 0) Modifier.focusRequester(focusRequester) else Modifier,
                )
            }
        }
    }
}

private fun hubStatusText(status: HubStatus): String =
    when {
        status.localNetworkBlocked -> "Local network access is off. Grant it in Settings, then reopen Home."
        status.advertiseFailed ->
            "This hub could not advertise on this network, so phones cannot find it. Reopen Home to try again."
        status.running ->
            "${status.hubName} · Serving on ${status.addressLabel} · " +
                "${status.connectedPhones} phone(s) connected"
        else -> "Starting the hub…"
    }
