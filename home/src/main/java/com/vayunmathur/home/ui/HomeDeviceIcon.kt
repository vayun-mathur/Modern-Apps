package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.formatHumidityPercent
import com.vayunmathur.home.domain.formatTemperatureC
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.DoorLockAttribute
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.HumidityAttribute
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.MatterDeviceType
import com.vayunmathur.home.protocol.OccupancyAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.TemperatureAttribute
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconLightbulb
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconSpeaker
import com.vayunmathur.library.ui.IconTv

/** Icon representing a Matter device by its primary [MatterDeviceType]. */
@Composable
fun HomeDeviceIcon(deviceType: Int?) {
    when (deviceType) {
        MatterDeviceType.ON_OFF_LIGHT,
        MatterDeviceType.DIMMABLE_LIGHT,
        MatterDeviceType.COLOR_TEMP_LIGHT,
        MatterDeviceType.EXTENDED_COLOR_LIGHT,
        -> IconLightbulb()
        MatterDeviceType.DOOR_LOCK -> IconLock()
        MatterDeviceType.SPEAKER -> IconSpeaker()
        MatterDeviceType.VIDEO_PLAYER -> IconTv()
        else -> IconHome()
    }
}

@Composable
internal fun matterStateText(state: CommissioningState): String =
    stringResource(
        when (state) {
            CommissioningState.DISCOVERED -> R.string.matter_state_discovered
            CommissioningState.COMMISSIONING -> R.string.matter_state_commissioning
            CommissioningState.OPERATIONAL -> R.string.matter_state_operational
            CommissioningState.FAILED -> R.string.matter_state_failed
        },
    )

internal fun deviceSummaryText(
    snapshot: HubSnapshotDto,
    device: DeviceDto,
): String {
    val attrs = snapshot.attributes.filter { it.nodeId == device.nodeId }
    val onOff =
        attrs.firstOrNull { it.clusterId == ClusterId.ON_OFF && it.attributeId == OnOffAttribute.ON_OFF }?.value
    val level =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.LEVEL_CONTROL && it.attributeId == LevelAttribute.CURRENT_LEVEL
            }?.value
    val lock =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.DOOR_LOCK && it.attributeId == DoorLockAttribute.LOCK_STATE
            }?.value
    val temp =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.TEMPERATURE_MEASUREMENT &&
                    it.attributeId == TemperatureAttribute.MEASURED_VALUE
            }?.value
            ?.let(::formatTemperatureC)
    val humidity =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.RELATIVE_HUMIDITY &&
                    it.attributeId == HumidityAttribute.MEASURED_VALUE
            }?.value
            ?.let(::formatHumidityPercent)
    val occupancy =
        attrs
            .firstOrNull {
                it.clusterId == ClusterId.OCCUPANCY_SENSING && it.attributeId == OccupancyAttribute.OCCUPANCY
            }?.value
    return listOfNotNull(
        onOff?.let { if (it == "true" || it == "1") "On" else "Off" },
        level?.let { "Level $it" },
        lock?.let { if (it == "1" || it.equals("locked", ignoreCase = true)) "Locked" else "Unlocked" },
        temp,
        humidity,
        occupancy?.let { if (it == "true" || it == "1") "Occupied" else "Clear" },
        if (!device.reachable) "Unreachable" else null,
    ).joinToString(" · ")
}
