package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.ColorTempScale
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.LevelScale
import com.vayunmathur.home.domain.formatHumidityPercent
import com.vayunmathur.home.domain.formatTemperatureC
import com.vayunmathur.home.platform.SharingCode
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.ColorAttribute
import com.vayunmathur.home.protocol.ColorCommand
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
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text

/**
 * Phone controls and management for one Matter device on the connected hub:
 * OnOff, LevelControl, ColorControl, DoorLock, sensor readouts, rename,
 * multi-admin sharing window, and removal.
 */
@Composable
fun DeviceScreen(
    snapshot: HubSnapshotDto?,
    nodeId: Long,
    status: String,
    sharingCode: SharingCode?,
    onNavigateBack: () -> Unit,
    onCommand: (Long, Int, Int, Int, Map<String, String>) -> Unit,
    onOpenCommission: (Long) -> Unit,
    onRename: (Long, String) -> Unit,
    onOpenSharingWindow: (Long) -> Unit,
    onRemove: (Long) -> Unit,
) {
    val device = snapshot?.devices?.firstOrNull { it.nodeId == nodeId }
    val endpointId = device?.endpoints?.firstOrNull()?.endpointId ?: 1
    val attrs = snapshot?.attributes?.filter { it.nodeId == nodeId }.orEmpty()
    val onOffValue =
        attrs.firstOrNull { it.clusterId == ClusterId.ON_OFF && it.attributeId == OnOffAttribute.ON_OFF }?.value
    val levelValue =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.LEVEL_CONTROL && it.attributeId == LevelAttribute.CURRENT_LEVEL
            }?.value
            ?.toIntOrNull() ?: 0
    val colorMiredsValue =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.COLOR_CONTROL &&
                    it.attributeId == ColorAttribute.COLOR_TEMPERATURE_MIREDS
            }?.value
            ?.toIntOrNull() ?: 320
    val lockValue =
        attrs
            .firstOrNull { it.clusterId == ClusterId.DOOR_LOCK && it.attributeId == DoorLockAttribute.LOCK_STATE }
            ?.value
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

    var sliderLevel by remember { mutableFloatStateOf(levelValue.toFloat()) }
    var sliderDragging by remember { mutableStateOf(false) }
    LaunchedEffect(levelValue) {
        if (!sliderDragging) sliderLevel = levelValue.toFloat()
    }

    var colorMireds by remember { mutableFloatStateOf(colorMiredsValue.toFloat()) }
    var colorDragging by remember { mutableStateOf(false) }
    LaunchedEffect(colorMiredsValue) {
        if (!colorDragging) colorMireds = colorMiredsValue.toFloat()
    }

    var editName by remember(device?.name) { mutableStateOf(device?.name.orEmpty()) }

    AppScaffold(
        title = device?.name ?: stringResource(R.string.device_title),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (status.isNotBlank()) {
                Text(status, color = MaterialTheme.colorScheme.error)
            }
            if (device == null) {
                Text(stringResource(R.string.device_missing))
            } else {
                val clusters = device.endpoints.flatMap { it.clusterIds }
                val matterState =
                    runCatching { CommissioningState.valueOf(device.commissioningState) }
                        .getOrDefault(CommissioningState.OPERATIONAL)
                if (matterState != CommissioningState.OPERATIONAL) {
                    Text(matterStateText(matterState))
                    if (
                        matterState == CommissioningState.DISCOVERED ||
                        matterState == CommissioningState.FAILED
                    ) {
                        Button(
                            onClick = { onOpenCommission(nodeId) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.matter_commission)) }
                    }
                }
                val vendorId = device.vendorId
                val productId = device.productId
                if (vendorId != null && productId != null) {
                    Text(
                        stringResource(R.string.matter_vendor_product, vendorId, productId),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (ClusterId.ON_OFF in clusters) {
                    val isOn = onOffValue == "true" || onOffValue == "1"
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.device_power)) },
                        supportingContent = { Text(if (isOn) "On" else "Off") },
                        trailingContent = {
                            Switch(
                                checked = isOn,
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
                        onValueChange = {
                            sliderDragging = true
                            sliderLevel = it
                        },
                        valueRange = 0f..LevelScale.MATTER_MAX.toFloat(),
                        onValueChangeFinished = {
                            sliderDragging = false
                            onCommand(
                                nodeId,
                                endpointId,
                                ClusterId.LEVEL_CONTROL,
                                LevelCommand.MOVE_TO_LEVEL,
                                mapOf(LevelCommand.ARG_LEVEL to LevelScale.fromSlider(sliderLevel).toString()),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(stringResource(R.string.device_level_value, LevelScale.fromSlider(sliderLevel)))
                }
                if (ClusterId.COLOR_CONTROL in clusters) {
                    Text(stringResource(R.string.device_color_temp), style = MaterialTheme.typography.titleSmall)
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
                                endpointId,
                                ClusterId.COLOR_CONTROL,
                                ColorCommand.MOVE_TO_COLOR_TEMP,
                                mapOf(
                                    ColorCommand.ARG_COLOR_TEMP_MIREDS to
                                        ColorTempScale.clampMireds(colorMireds).toString(),
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(
                            R.string.device_color_temp_value,
                            ColorTempScale.miredsToKelvin(ColorTempScale.clampMireds(colorMireds)),
                        ),
                    )
                }
                if (ClusterId.DOOR_LOCK in clusters) {
                    val locked = lockValue == "1" || lockValue.equals("locked", ignoreCase = true)
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.device_lock)) },
                        supportingContent = {
                            Text(
                                stringResource(if (locked) R.string.device_locked else R.string.device_unlocked),
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = locked,
                                onCheckedChange = { shouldLock ->
                                    onCommand(
                                        nodeId,
                                        endpointId,
                                        ClusterId.DOOR_LOCK,
                                        if (shouldLock) DoorLockCommand.LOCK else DoorLockCommand.UNLOCK,
                                        emptyMap(),
                                    )
                                },
                            )
                        },
                    )
                }
                if (tempDisplay != null) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.device_temperature)) },
                        trailingContent = { Text(tempDisplay) },
                    )
                }
                if (humidityDisplay != null) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.device_humidity)) },
                        trailingContent = { Text(humidityDisplay) },
                    )
                }
                if (occupancyValue != null) {
                    val occupied = occupancyValue == "true" || occupancyValue == "1"
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.device_occupancy)) },
                        trailingContent = {
                            Text(stringResource(if (occupied) R.string.device_occupied else R.string.device_clear))
                        },
                    )
                }
                if (clusters.isEmpty() && tempDisplay == null && humidityDisplay == null && occupancyValue == null) {
                    Text(stringResource(R.string.device_no_controls))
                }

                LabeledTextField(
                    value = editName,
                    onValueChange = { editName = it },
                    label = stringResource(R.string.device_rename_label),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { onRename(nodeId, editName.trim()) },
                    enabled = editName.isNotBlank() && editName.trim() != device.name,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.device_rename_save)) }

                if (matterState == CommissioningState.OPERATIONAL) {
                    OutlinedButton(
                        onClick = { onOpenSharingWindow(nodeId) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.device_share)) }
                }
                if (sharingCode != null) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.device_share_manual, sharingCode.manualCode))
                            if (sharingCode.qrCode.isNotBlank()) {
                                Text(sharingCode.qrCode, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = { onRemove(nodeId) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.device_remove)) }
            }
        }
    }
}
