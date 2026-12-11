package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.attributeForCluster
import com.vayunmathur.home.domain.formatHumidityPercent
import com.vayunmathur.home.domain.formatTemperatureC
import com.vayunmathur.home.domain.parseLevel
import com.vayunmathur.home.domain.parseOccupancy
import com.vayunmathur.home.domain.parseOnOff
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
fun HomeDeviceIcon(
    deviceType: Int?,
    modifier: Modifier = Modifier,
) {
    when (deviceType) {
        MatterDeviceType.ON_OFF_LIGHT,
        MatterDeviceType.DIMMABLE_LIGHT,
        MatterDeviceType.COLOR_TEMP_LIGHT,
        MatterDeviceType.EXTENDED_COLOR_LIGHT,
        -> IconLightbulb(modifier = modifier)
        MatterDeviceType.DOOR_LOCK -> IconLock(modifier = modifier)
        MatterDeviceType.SPEAKER -> IconSpeaker(modifier = modifier)
        MatterDeviceType.VIDEO_PLAYER -> IconTv(modifier = modifier)
        else -> IconHome(modifier = modifier)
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

@Composable
internal fun deviceSummaryText(
    snapshot: HubSnapshotDto,
    device: DeviceDto,
): String {
    val attrs = snapshot.attributes
    val onOff = attributeForCluster(attrs, device, ClusterId.ON_OFF, OnOffAttribute.ON_OFF)
    val level = attributeForCluster(attrs, device, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL)
    val lock = attributeForCluster(attrs, device, ClusterId.DOOR_LOCK, DoorLockAttribute.LOCK_STATE)
    val temp =
        attributeForCluster(attrs, device, ClusterId.TEMPERATURE_MEASUREMENT, TemperatureAttribute.MEASURED_VALUE)
            ?.let(::formatTemperatureC)
    val humidity =
        attributeForCluster(attrs, device, ClusterId.RELATIVE_HUMIDITY, HumidityAttribute.MEASURED_VALUE)
            ?.let(::formatHumidityPercent)
    val occupancy = attributeForCluster(attrs, device, ClusterId.OCCUPANCY_SENSING, OccupancyAttribute.OCCUPANCY)
    return listOfNotNull(
        onOff?.let(::parseOnOff)?.let { stringResource(if (it) R.string.device_on else R.string.device_off) },
        level?.let(::parseLevel)?.let { stringResource(R.string.device_level_short, it) },
        lock?.let {
            val locked = it == "1" || it.equals("locked", ignoreCase = true)
            stringResource(if (locked) R.string.device_locked else R.string.device_unlocked)
        },
        temp,
        humidity,
        occupancy?.let(::parseOccupancy)?.let {
            stringResource(if (it) R.string.device_occupied else R.string.device_clear)
        },
        if (!device.reachable) stringResource(R.string.device_unreachable) else null,
    ).joinToString(" · ")
}
