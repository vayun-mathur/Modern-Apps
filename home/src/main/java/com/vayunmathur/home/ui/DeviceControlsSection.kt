package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.ColorTempScale
import com.vayunmathur.home.domain.LevelScale
import com.vayunmathur.home.domain.attributeForCluster
import com.vayunmathur.home.domain.endpointForCluster
import com.vayunmathur.home.domain.formatHumidityPercent
import com.vayunmathur.home.domain.formatTemperatureC
import com.vayunmathur.home.domain.parseLevel
import com.vayunmathur.home.domain.parseOccupancy
import com.vayunmathur.home.domain.parseOnOff
import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.ColorAttribute
import com.vayunmathur.home.protocol.ColorCommand
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.DoorLockAttribute
import com.vayunmathur.home.protocol.DoorLockCommand
import com.vayunmathur.home.protocol.HumidityAttribute
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OccupancyAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.OnOffCommand
import com.vayunmathur.home.protocol.TemperatureAttribute
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text

/** Interactive cluster controls and sensor readouts for one Matter device. */
@Composable
fun DeviceControlsSection(
    device: DeviceDto,
    attributes: List<AttributeDto>,
    onCommand: (Long, Int, Int, Int, Map<String, String>) -> Unit,
) {
    val nodeId = device.nodeId
    val clusters = device.endpoints.flatMap { it.clusterIds }
    val onOffValue = attributeForCluster(attributes, device, ClusterId.ON_OFF, OnOffAttribute.ON_OFF)
    val levelValue =
        attributeForCluster(attributes, device, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL)
            ?.let(::parseLevel) ?: 0
    val colorMiredsValue =
        attributeForCluster(attributes, device, ClusterId.COLOR_CONTROL, ColorAttribute.COLOR_TEMPERATURE_MIREDS)
            ?.toIntOrNull()
            ?.coerceIn(ColorTempScale.MIN_MIREDS, ColorTempScale.MAX_MIREDS) ?: 320
    val lockValue = attributeForCluster(attributes, device, ClusterId.DOOR_LOCK, DoorLockAttribute.LOCK_STATE)
    val tempDisplay =
        attributeForCluster(attributes, device, ClusterId.TEMPERATURE_MEASUREMENT, TemperatureAttribute.MEASURED_VALUE)
            ?.let(::formatTemperatureC)
    val humidityDisplay =
        attributeForCluster(attributes, device, ClusterId.RELATIVE_HUMIDITY, HumidityAttribute.MEASURED_VALUE)
            ?.let(::formatHumidityPercent)
    val occupancy =
        attributeForCluster(attributes, device, ClusterId.OCCUPANCY_SENSING, OccupancyAttribute.OCCUPANCY)
            ?.let(::parseOccupancy)

    var sliderLevel by remember(nodeId) { mutableFloatStateOf(levelValue.toFloat()) }
    var sliderDragging by remember(nodeId) { mutableStateOf(false) }
    LaunchedEffect(nodeId, levelValue) {
        if (!sliderDragging) sliderLevel = levelValue.toFloat()
    }

    var colorMireds by remember(nodeId) { mutableFloatStateOf(colorMiredsValue.toFloat()) }
    var colorDragging by remember(nodeId) { mutableStateOf(false) }
    LaunchedEffect(nodeId, colorMiredsValue) {
        if (!colorDragging) colorMireds = colorMiredsValue.toFloat()
    }

    val hasInteractiveControl =
        ClusterId.ON_OFF in clusters ||
            ClusterId.LEVEL_CONTROL in clusters ||
            ClusterId.COLOR_CONTROL in clusters ||
            ClusterId.DOOR_LOCK in clusters

    if (ClusterId.ON_OFF in clusters) {
        val isOn = onOffValue?.let(::parseOnOff) == true
        val onOffEndpoint = endpointForCluster(device.endpoints, ClusterId.ON_OFF)
        ToggleControlRow(
            label = stringResource(R.string.device_power),
            stateLabel = stringResource(if (isOn) R.string.device_on else R.string.device_off),
            checked = isOn,
            onCheckedChange = { on ->
                onCommand(
                    nodeId,
                    onOffEndpoint,
                    ClusterId.ON_OFF,
                    if (on) OnOffCommand.ON else OnOffCommand.OFF,
                    emptyMap(),
                )
            },
        )
    }
    if (ClusterId.LEVEL_CONTROL in clusters) {
        val levelEndpoint = endpointForCluster(device.endpoints, ClusterId.LEVEL_CONTROL)
        val levelLabel = stringResource(R.string.device_level)
        val levelValueText = stringResource(R.string.device_level_value, LevelScale.fromSlider(sliderLevel))
        SliderHeader(label = levelLabel, valueText = levelValueText)
        Slider(
            value = sliderLevel,
            onValueChange = {
                sliderDragging = true
                sliderLevel = it
            },
            valueRange = 0f..LevelScale.MATTER_MAX.toFloat(),
            onValueChangeFinished = {
                sliderDragging = false
                onCommand(
                    nodeId,
                    levelEndpoint,
                    ClusterId.LEVEL_CONTROL,
                    LevelCommand.MOVE_TO_LEVEL,
                    mapOf(LevelCommand.ARG_LEVEL to LevelScale.fromSlider(sliderLevel).toString()),
                )
            },
            modifier =
                Modifier.fillMaxWidth().semantics {
                    contentDescription = levelLabel
                    stateDescription = levelValueText
                },
        )
    }
    if (ClusterId.COLOR_CONTROL in clusters) {
        val colorEndpoint = endpointForCluster(device.endpoints, ClusterId.COLOR_CONTROL)
        val colorLabel = stringResource(R.string.device_color_temp)
        val colorValueText =
            stringResource(
                R.string.device_color_temp_value,
                ColorTempScale.miredsToKelvin(ColorTempScale.clampMireds(colorMireds)),
            )
        SliderHeader(label = colorLabel, valueText = colorValueText)
        Slider(
            value = colorMireds,
            onValueChange = {
                colorDragging = true
                colorMireds = it
            },
            valueRange = ColorTempScale.MIN_MIREDS.toFloat()..ColorTempScale.MAX_MIREDS.toFloat(),
            onValueChangeFinished = {
                colorDragging = false
                onCommand(
                    nodeId,
                    colorEndpoint,
                    ClusterId.COLOR_CONTROL,
                    ColorCommand.MOVE_TO_COLOR_TEMP,
                    mapOf(ColorCommand.ARG_COLOR_TEMP_MIREDS to ColorTempScale.clampMireds(colorMireds).toString()),
                )
            },
            modifier =
                Modifier.fillMaxWidth().semantics {
                    contentDescription = colorLabel
                    stateDescription = colorValueText
                },
        )
    }
    if (ClusterId.DOOR_LOCK in clusters) {
        val locked = lockValue == "1" || lockValue.equals("locked", ignoreCase = true)
        val lockEndpoint = endpointForCluster(device.endpoints, ClusterId.DOOR_LOCK)
        ToggleControlRow(
            label = stringResource(R.string.device_lock),
            stateLabel = stringResource(if (locked) R.string.device_locked else R.string.device_unlocked),
            checked = locked,
            onCheckedChange = { shouldLock ->
                onCommand(
                    nodeId,
                    lockEndpoint,
                    ClusterId.DOOR_LOCK,
                    if (shouldLock) DoorLockCommand.LOCK else DoorLockCommand.UNLOCK,
                    emptyMap(),
                )
            },
        )
    }
    if (tempDisplay != null) {
        ReadoutRow(stringResource(R.string.device_temperature), tempDisplay)
    }
    if (humidityDisplay != null) {
        ReadoutRow(stringResource(R.string.device_humidity), humidityDisplay)
    }
    if (occupancy != null) {
        ReadoutRow(
            stringResource(R.string.device_occupancy),
            stringResource(if (occupancy) R.string.device_occupied else R.string.device_clear),
        )
    }
    if (!hasInteractiveControl && tempDisplay == null && humidityDisplay == null && occupancy == null) {
        Text(
            stringResource(R.string.device_no_controls),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ToggleControlRow(
    label: String,
    stateLabel: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        modifier =
            Modifier.toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
        headlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(stateLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    )
}

@Composable
private fun SliderHeader(
    label: String,
    valueText: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            valueText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun ReadoutRow(
    label: String,
    value: String,
) {
    ListItem(
        headlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = { Text(value, maxLines = 1) },
    )
}
