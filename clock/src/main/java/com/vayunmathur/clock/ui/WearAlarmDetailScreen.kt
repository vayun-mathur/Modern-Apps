package com.vayunmathur.clock.ui

import android.content.Intent
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.DisplayOnlyReason
import com.vayunmathur.clock.domain.WearAlarmDisplayState
import com.vayunmathur.clock.domain.formatWearAlarmDays
import com.vayunmathur.clock.domain.formatWearAlarmTime
import com.vayunmathur.clock.domain.resolveWearAlarmDisplay
import com.vayunmathur.clock.platform.WatchAlarmScheduler
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** One synced alarm: its time and exactly what the watch will (or will not) do for it. */
@Composable
fun WearAlarmDetailScreen(
    store: WearClockStore,
    alarmId: Long,
) {
    val persisted by store.state.collectAsState()
    val context = LocalContext.current
    val is24Hour = DateFormat.is24HourFormat(context)
    val scope = rememberCoroutineScope()
    val alarm = persisted.snapshot.alarms.firstOrNull { it.alarmId == alarmId }
    val nowMillis = System.currentTimeMillis()
    val state =
        alarm?.let {
            resolveWearAlarmDisplay(
                it,
                persisted.armedRecords.firstOrNull { record -> record.alarmId == it.alarmId },
                persisted.armFailures.firstOrNull { failure -> failure.alarmId == it.alarmId },
                nowMillis,
            )
        }
    val cannotOpenExactSettings = stringResource(R.string.cannot_open_exact_alarm_settings)
    WearAlarmDetailContent(
        alarm = alarm,
        state = state,
        is24Hour = is24Hour,
        canScheduleExact = WatchAlarmScheduler.canScheduleExact(context),
        onRearm = { WearLinkBridge.rearmFromStore(context) },
        onOpenExactSettings = {
            ExternalIntents.launch(
                context,
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = "package:${context.packageName}".toUri()
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                },
                cannotOpenExactSettings,
            )
        },
        onOpenOnPhone = {
            scope.launch {
                WearLinkBridge
                    .get(context)
                    .sendMessage("/clock/open-on-phone", ByteArray(0))
            }
        },
    )
}

@Composable
internal fun WearAlarmDetailContent(
    alarm: com.vayunmathur.library.wearlink.clock.WearClockAlarm?,
    state: WearAlarmDisplayState?,
    is24Hour: Boolean,
    canScheduleExact: Boolean,
    onRearm: () -> Unit,
    onOpenExactSettings: () -> Unit,
    onOpenOnPhone: () -> Unit,
) {
    ScalingLazyColumn(contentPadding = WEAR_DETAIL_LIST_CONTENT_PADDING) {
        item {
            Text(
                stringResource(R.string.wear_alarms),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .semantics { heading() },
            )
        }
        if (alarm == null) {
            item {
                Text(
                    stringResource(R.string.wear_alarm_gone),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            item {
                Text(
                    formatWearAlarmTime(alarm.hour, alarm.minute, is24Hour),
                    style = MaterialTheme.typography.display2,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
            val detail =
                listOf(alarm.label, formatWearAlarmDays(alarm.daysMask))
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            if (detail.isNotBlank()) {
                item {
                    Text(
                        detail,
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
            item {
                Text(
                    wearAlarmStateText(requireNotNull(state)),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            if (state is WearAlarmDisplayState.Armed) {
                item {
                    val next =
                        Instant
                            .fromEpochMilliseconds(state.nextTriggerMillis)
                            .toLocalDateTime(TimeZone.currentSystemDefault())
                    Text(
                        stringResource(
                            R.string.wear_next_ring,
                            "${next.date} ${formatWearAlarmTime(next.hour, next.minute, is24Hour)}",
                        ),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
            if (alarm.enabled && state is WearAlarmDisplayState.DisplayOnly) {
                item {
                    Chip(
                        onClick = onRearm,
                        label = {
                            Text(
                                stringResource(R.string.wear_rearm),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = ChipDefaults.primaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                }
                if (!canScheduleExact) {
                    item {
                        Chip(
                            onClick = onOpenExactSettings,
                            label = {
                                Text(
                                    stringResource(R.string.wear_exact_settings),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }
        wearOpenOnPhoneItem(
            onClick = onOpenOnPhone,
            icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
        )
    }
}

@Composable
private fun wearAlarmStateText(state: WearAlarmDisplayState): String =
    when (state) {
        is WearAlarmDisplayState.Armed ->
            stringResource(if (state.exact) R.string.wear_armed_detail else R.string.wear_armed_inexact_detail)
        is WearAlarmDisplayState.DisplayOnly ->
            when (state.reason) {
                DisplayOnlyReason.DISABLED_ON_PHONE -> stringResource(R.string.wear_alarm_off)
                DisplayOnlyReason.NOT_YET_ARMED -> stringResource(R.string.wear_not_armed_detail)
                DisplayOnlyReason.SCHEDULING_FAILED -> stringResource(R.string.wear_arm_failed_detail)
            }
    }
