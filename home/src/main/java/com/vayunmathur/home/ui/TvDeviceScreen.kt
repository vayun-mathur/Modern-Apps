package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.DeviceBackend
import com.vayunmathur.home.domain.HubState
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.OnOffCommand
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.TvSwitchRow
import com.vayunmathur.library.ui.IconVolumeUp

/**
 * TV-local controls for one device, driven through the hub's own command
 * path so the TV and connected phones always see the same state.
 */
@Composable
fun TvDeviceScreen(
    state: HubState,
    nodeId: Long,
    onNavigateBack: () -> Unit,
    onCommand: (Long, Int, Int, Int, Map<String, String>) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    TvInitialFocus(focusRequester)
    val device = state.devices.firstOrNull { it.nodeId == nodeId }
    val endpointId = device?.endpoints?.keys?.firstOrNull() ?: 1
    val onOff =
        state.attributes
            .firstOrNull {
                it.nodeId == nodeId && it.clusterId == ClusterId.ON_OFF && it.attributeId == OnOffAttribute.ON_OFF
            }?.value == "true"
    val level =
        state.attributes
            .firstOrNull {
                it.nodeId == nodeId &&
                    it.clusterId == ClusterId.LEVEL_CONTROL &&
                    it.attributeId == LevelAttribute.CURRENT_LEVEL
            }?.value
            ?.toIntOrNull() ?: 0

    Column(
        modifier = Modifier.padding(horizontal = 48.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = device?.name ?: stringResource(R.string.device_title),
            style = MaterialTheme.typography.headlineMedium,
        )
        if (device == null) {
            Text(stringResource(R.string.device_missing))
        } else {
            val clusters = device.endpoints.values.flatten()
            if (device.backend == DeviceBackend.MATTER_NODE) {
                Text(matterStateText(device.commissioningState))
                Text(stringResource(R.string.matter_unavailable))
            }
            if (ClusterId.ON_OFF in clusters) {
                TvSwitchRow(
                    headline = stringResource(R.string.device_power),
                    checked = onOff,
                    onCheckedChange = { on ->
                        onCommand(
                            nodeId,
                            endpointId,
                            ClusterId.ON_OFF,
                            if (on) OnOffCommand.ON else OnOffCommand.OFF,
                            emptyMap(),
                        )
                    },
                    modifier = Modifier.focusRequester(focusRequester),
                )
            }
            if (ClusterId.LEVEL_CONTROL in clusters) {
                Text("Level: $level", style = MaterialTheme.typography.titleMedium)
                TvButton(
                    text = stringResource(R.string.tv_level_down),
                    onClick = {
                        onCommand(
                            nodeId,
                            endpointId,
                            ClusterId.LEVEL_CONTROL,
                            LevelCommand.MOVE_TO_LEVEL,
                            mapOf(LevelCommand.ARG_LEVEL to (level - 32).coerceAtLeast(0).toString()),
                        )
                    },
                )
                TvButton(
                    text = stringResource(R.string.tv_level_up),
                    icon = { IconVolumeUp() },
                    onClick = {
                        onCommand(
                            nodeId,
                            endpointId,
                            ClusterId.LEVEL_CONTROL,
                            LevelCommand.MOVE_TO_LEVEL,
                            mapOf(LevelCommand.ARG_LEVEL to (level + 32).coerceAtMost(254).toString()),
                        )
                    },
                )
            }
        }
        TvButton(text = stringResource(R.string.tv_back), onClick = onNavigateBack)
    }
}
