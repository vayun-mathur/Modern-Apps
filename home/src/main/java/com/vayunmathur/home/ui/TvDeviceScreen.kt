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
import com.vayunmathur.home.domain.formatHumidityPercent
import com.vayunmathur.home.domain.formatTemperatureC
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.DoorLockAttribute
import com.vayunmathur.home.protocol.DoorLockCommand
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.HumidityAttribute
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OccupancyAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.OnOffCommand
import com.vayunmathur.home.protocol.TemperatureAttribute
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.TvSwitchRow
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconVolumeUp

/** TV client D-pad controls for one Matter device on the connected hub. */
@Composable
fun TvDeviceScreen(
    snapshot: HubSnapshotDto?,
    nodeId: Long,
    onNavigateBack: () -> Unit,
    onCommand: (Long, Int, Int, Int, Map<String, String>) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    TvInitialFocus(focusRequester)
    val device = snapshot?.devices?.firstOrNull { it.nodeId == nodeId }
    val endpointId = device?.endpoints?.firstOrNull()?.endpointId ?: 1
    val attrs = snapshot?.attributes?.filter { it.nodeId == nodeId }.orEmpty()
    val onOff =
        attrs.firstOrNull { it.clusterId == ClusterId.ON_OFF && it.attributeId == OnOffAttribute.ON_OFF }?.value ==
            "true"
    val level =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.LEVEL_CONTROL && it.attributeId == LevelAttribute.CURRENT_LEVEL
            }?.value
            ?.toIntOrNull() ?: 0
    val lockValue =
        attrs
            .firstOrNull { it.clusterId == ClusterId.DOOR_LOCK && it.attributeId == DoorLockAttribute.LOCK_STATE }
            ?.value
    val locked = lockValue == "1" || lockValue.equals("locked", ignoreCase = true)
    val tempDisplay =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.TEMPERATURE_MEASUREMENT &&
                    it.attributeId == TemperatureAttribute.MEASURED_VALUE
            }?.value
            ?.let(::formatTemperatureC)
    val humidityDisplay =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.RELATIVE_HUMIDITY &&
                    it.attributeId == HumidityAttribute.MEASURED_VALUE
            }?.value
            ?.let(::formatHumidityPercent)
    val occupancyValue =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.OCCUPANCY_SENSING && it.attributeId == OccupancyAttribute.OCCUPANCY
            }?.value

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
            val clusters = device.endpoints.flatMap { it.clusterIds }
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
            if (ClusterId.DOOR_LOCK in clusters) {
                TvButton(
                    text = stringResource(if (locked) R.string.tv_unlock else R.string.tv_lock),
                    icon = { IconLock() },
                    onClick = {
                        onCommand(
                            nodeId,
                            endpointId,
                            ClusterId.DOOR_LOCK,
                            if (locked) DoorLockCommand.UNLOCK else DoorLockCommand.LOCK,
                            emptyMap(),
                        )
                    },
                )
            }
            if (tempDisplay != null) {
                Text("${stringResource(R.string.device_temperature)}: $tempDisplay")
            }
            if (humidityDisplay != null) {
                Text("${stringResource(R.string.device_humidity)}: $humidityDisplay")
            }
            if (occupancyValue != null) {
                val occupied = occupancyValue == "true" || occupancyValue == "1"
                Text(
                    "${stringResource(R.string.device_occupancy)}: " +
                        stringResource(if (occupied) R.string.device_occupied else R.string.device_clear),
                )
            }
        }
        TvButton(text = stringResource(R.string.tv_back), onClick = onNavigateBack)
    }
}
