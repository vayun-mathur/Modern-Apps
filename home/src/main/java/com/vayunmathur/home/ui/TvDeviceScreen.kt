package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.attributeForCluster
import com.vayunmathur.home.domain.endpointForCluster
import com.vayunmathur.home.domain.formatHumidityPercent
import com.vayunmathur.home.domain.formatTemperatureC
import com.vayunmathur.home.domain.parseLevel
import com.vayunmathur.home.domain.parseOccupancy
import com.vayunmathur.home.domain.parseOnOff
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
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconRemove

/** TV client D-pad controls for one Matter device on the connected hub. */
@Composable
fun TvDeviceScreen(
    snapshot: HubSnapshotDto?,
    nodeId: Long,
    onNavigateBack: () -> Unit,
    onCommand: (Long, Int, Int, Int, Map<String, String>) -> Unit,
    status: String = "",
) {
    val focusRequester = remember { FocusRequester() }
    val device = snapshot?.devices?.firstOrNull { it.nodeId == nodeId }
    val clusters = device?.endpoints?.flatMap { it.clusterIds }.orEmpty()
    val hasOnOff = ClusterId.ON_OFF in clusters
    val hasLevel = ClusterId.LEVEL_CONTROL in clusters
    val hasLock = ClusterId.DOOR_LOCK in clusters
    TvInitialFocus(focusRequester, key = listOf(device?.nodeId, hasOnOff, hasLevel, hasLock))
    val attrs = snapshot?.attributes.orEmpty()
    val onOff =
        device
            ?.let { attributeForCluster(attrs, it, ClusterId.ON_OFF, OnOffAttribute.ON_OFF) }
            ?.let(::parseOnOff) == true
    val level =
        device
            ?.let { attributeForCluster(attrs, it, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL) }
            ?.let(::parseLevel) ?: 0
    val lockValue = device?.let { attributeForCluster(attrs, it, ClusterId.DOOR_LOCK, DoorLockAttribute.LOCK_STATE) }
    val locked = lockValue == "1" || lockValue.equals("locked", ignoreCase = true)
    val tempDisplay =
        device
            ?.let {
                attributeForCluster(attrs, it, ClusterId.TEMPERATURE_MEASUREMENT, TemperatureAttribute.MEASURED_VALUE)
            }?.let(::formatTemperatureC)
    val humidityDisplay =
        device
            ?.let {
                attributeForCluster(attrs, it, ClusterId.RELATIVE_HUMIDITY, HumidityAttribute.MEASURED_VALUE)
            }?.let(::formatHumidityPercent)
    val occupancy =
        device
            ?.let { attributeForCluster(attrs, it, ClusterId.OCCUPANCY_SENSING, OccupancyAttribute.OCCUPANCY) }
            ?.let(::parseOccupancy)

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = device?.name ?: stringResource(R.string.device_title),
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (status.isNotBlank()) {
            Text(text = status)
        }
        if (device == null) {
            Text(stringResource(R.string.device_missing))
        } else {
            if (hasOnOff) {
                val onOffEndpoint = endpointForCluster(device.endpoints, ClusterId.ON_OFF)
                TvSwitchRow(
                    headline = stringResource(R.string.device_power),
                    checked = onOff,
                    onCheckedChange = { on ->
                        onCommand(
                            nodeId,
                            onOffEndpoint,
                            ClusterId.ON_OFF,
                            if (on) OnOffCommand.ON else OnOffCommand.OFF,
                            emptyMap(),
                        )
                    },
                    modifier = Modifier.focusRequester(focusRequester),
                )
            }
            if (hasLevel) {
                val levelEndpoint = endpointForCluster(device.endpoints, ClusterId.LEVEL_CONTROL)
                Text(
                    stringResource(R.string.device_level_value, level),
                    style = MaterialTheme.typography.titleMedium,
                )
                TvButton(
                    text = stringResource(R.string.tv_level_down),
                    icon = { IconRemove() },
                    onClick = {
                        onCommand(
                            nodeId,
                            levelEndpoint,
                            ClusterId.LEVEL_CONTROL,
                            LevelCommand.MOVE_TO_LEVEL,
                            mapOf(LevelCommand.ARG_LEVEL to (level - 32).coerceAtLeast(0).toString()),
                        )
                    },
                    modifier = if (!hasOnOff) Modifier.focusRequester(focusRequester) else Modifier,
                )
                TvButton(
                    text = stringResource(R.string.tv_level_up),
                    icon = { IconAdd() },
                    onClick = {
                        onCommand(
                            nodeId,
                            levelEndpoint,
                            ClusterId.LEVEL_CONTROL,
                            LevelCommand.MOVE_TO_LEVEL,
                            mapOf(LevelCommand.ARG_LEVEL to (level + 32).coerceAtMost(254).toString()),
                        )
                    },
                )
            }
            if (hasLock) {
                val lockEndpoint = endpointForCluster(device.endpoints, ClusterId.DOOR_LOCK)
                TvButton(
                    text = stringResource(if (locked) R.string.tv_unlock else R.string.tv_lock),
                    icon = { IconLock() },
                    onClick = {
                        onCommand(
                            nodeId,
                            lockEndpoint,
                            ClusterId.DOOR_LOCK,
                            if (locked) DoorLockCommand.UNLOCK else DoorLockCommand.LOCK,
                            emptyMap(),
                        )
                    },
                    modifier = if (!hasOnOff && !hasLevel) Modifier.focusRequester(focusRequester) else Modifier,
                )
            }
            if (tempDisplay != null) {
                Text("${stringResource(R.string.device_temperature)}: $tempDisplay")
            }
            if (humidityDisplay != null) {
                Text("${stringResource(R.string.device_humidity)}: $humidityDisplay")
            }
            if (occupancy != null) {
                Text(
                    "${stringResource(R.string.device_occupancy)}: " +
                        stringResource(if (occupancy) R.string.device_occupied else R.string.device_clear),
                )
            }
            val hasAnyDisplay =
                hasOnOff || hasLevel || hasLock || tempDisplay != null || humidityDisplay != null || occupancy != null
            if (!hasAnyDisplay) {
                Text(stringResource(R.string.device_no_controls))
            }
        }
        val focusBack = device == null || (!hasOnOff && !hasLevel && !hasLock)
        TvButton(
            text = stringResource(R.string.tv_back),
            onClick = onNavigateBack,
            modifier = if (focusBack) Modifier.focusRequester(focusRequester) else Modifier,
        )
    }
}
