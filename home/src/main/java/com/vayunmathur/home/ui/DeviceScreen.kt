package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.OnOffCommand
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text

/**
 * Phone controls for one device: on/off and level where the device offers
 * those clusters. Commands go to the hub, which actuates and broadcasts
 * the resulting state back.
 */
@Composable
fun DeviceScreen(
    snapshot: HubSnapshotDto?,
    nodeId: Long,
    status: String,
    onNavigateBack: () -> Unit,
    onCommand: (Long, Int, Int, Int, Map<String, String>) -> Unit,
) {
    val device = snapshot?.devices?.firstOrNull { it.nodeId == nodeId }
    val endpointId = device?.endpoints?.firstOrNull()?.endpointId ?: 1
    val onOffValue =
        snapshot
            ?.attributes
            ?.firstOrNull {
                it.nodeId == nodeId && it.clusterId == ClusterId.ON_OFF && it.attributeId == OnOffAttribute.ON_OFF
            }?.value
    val levelValue =
        snapshot
            ?.attributes
            ?.firstOrNull {
                it.nodeId == nodeId &&
                    it.clusterId == ClusterId.LEVEL_CONTROL &&
                    it.attributeId == LevelAttribute.CURRENT_LEVEL
            }?.value
            ?.toIntOrNull() ?: 0
    var sliderLevel by remember(levelValue) { mutableFloatStateOf(levelValue.toFloat()) }

    AppScaffold(
        title = device?.name ?: stringResource(R.string.device_title),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (status.isNotBlank()) {
                Text(status, color = MaterialTheme.colorScheme.error)
            }
            if (device == null) {
                Text(stringResource(R.string.device_missing))
            } else {
                val clusters = device.endpoints.flatMap { it.clusterIds }
                if (ClusterId.ON_OFF in clusters) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.device_power)) },
                        supportingContent = { Text(if (onOffValue == "true") "On" else "Off") },
                        trailingContent = {
                            Switch(
                                checked = onOffValue == "true",
                                onCheckedChange = { on ->
                                    onCommand(
                                        nodeId,
                                        endpointId,
                                        ClusterId.ON_OFF,
                                        if (on) OnOffCommand.ON else OnOffCommand.OFF,
                                        emptyMap(),
                                    )
                                },
                            )
                        },
                    )
                }
                if (ClusterId.LEVEL_CONTROL in clusters) {
                    Text(stringResource(R.string.device_level), style = MaterialTheme.typography.titleSmall)
                    Slider(
                        value = sliderLevel,
                        onValueChange = { sliderLevel = it },
                        valueRange = 0f..254f,
                        onValueChangeFinished = {
                            onCommand(
                                nodeId,
                                endpointId,
                                ClusterId.LEVEL_CONTROL,
                                LevelCommand.MOVE_TO_LEVEL,
                                mapOf(LevelCommand.ARG_LEVEL to sliderLevel.toInt().toString()),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(stringResource(R.string.device_level_value, sliderLevel.toInt()))
                }
                if (clusters.isEmpty()) {
                    Text(stringResource(R.string.device_no_controls))
                }
            }
        }
    }
}
