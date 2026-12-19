package com.vayunmathur.clock.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.WearAlarmDisplayState
import com.vayunmathur.clock.domain.formatWearAlarmDays
import com.vayunmathur.clock.domain.formatWearAlarmTime
import com.vayunmathur.clock.domain.resolveWearAlarmDisplay
import com.vayunmathur.library.wearlink.clock.WearClockAlarm

/**
 * Standalone watch Alarm root screen: synced alarms. A row says "Armed" only
 * when the store holds arming proof for it; everything else is labelled
 * display-only with its reason — the phone's enabled flag alone never earns
 * the armed label. Tapping a row pushes [WearAlarmRoute.Detail] inside the
 * Alarm task.
 */
@Composable
fun WearAlarmsScreen(
    store: WearClockStore,
    contentPadding: PaddingValues = WEAR_DETAIL_LIST_CONTENT_PADDING,
    onOpenAlarm: (Long) -> Unit,
) {
    val persisted by store.state.collectAsState()
    val context = LocalContext.current
    val is24Hour = DateFormat.is24HourFormat(context)
    val nowMillis = remember(persisted) { System.currentTimeMillis() }
    WearAlarmsContent(
        persisted = persisted,
        nowMillis = nowMillis,
        is24Hour = is24Hour,
        contentPadding = contentPadding,
        onOpenAlarm = onOpenAlarm,
    )
}

/**
 * Stateless alarms body behind [WearAlarmsScreen]: snapshot and instant are
 * parameters, so Compose previews (src/screenshotTest) render literal fixtures
 * at a fixed time with no store or phone.
 */
@Composable
internal fun WearAlarmsContent(
    persisted: com.vayunmathur.clock.data.WearClockPersisted,
    nowMillis: Long,
    is24Hour: Boolean = false,
    contentPadding: PaddingValues = WEAR_DETAIL_LIST_CONTENT_PADDING,
    onOpenAlarm: (Long) -> Unit,
) {
    val listState = rememberTransformingLazyColumnState()
    Scaffold(timeText = { TimeText() }) {
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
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
            if (persisted.snapshot.alarms.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.wear_alarms_empty),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            } else {
                items(persisted.snapshot.alarms, key = { it.alarmId }) { alarm ->
                    val state =
                        resolveWearAlarmDisplay(
                            alarm,
                            persisted.armedRecords.firstOrNull { it.alarmId == alarm.alarmId },
                            persisted.armFailures.firstOrNull { it.alarmId == alarm.alarmId },
                            nowMillis,
                        )
                    WearAlarmChip(alarm, state, is24Hour) { onOpenAlarm(alarm.alarmId) }
                }
            }
        }
    }
}

/** One alarm row: time + label, and its honest armed/display-only status. */
@Composable
private fun WearAlarmChip(
    alarm: WearClockAlarm,
    state: WearAlarmDisplayState,
    is24Hour: Boolean,
    onClick: () -> Unit,
) {
    val status =
        when (state) {
            is WearAlarmDisplayState.Armed ->
                stringResource(if (state.exact) R.string.wear_armed else R.string.wear_armed_inexact)
            is WearAlarmDisplayState.DisplayOnly ->
                when (state.reason) {
                    com.vayunmathur.clock.domain.DisplayOnlyReason.DISABLED_ON_PHONE ->
                        stringResource(R.string.wear_alarm_off)
                    else -> stringResource(R.string.wear_display_only)
                }
        }
    Chip(
        onClick = onClick,
        label = {
            Text(
                "${formatWearAlarmTime(alarm.hour, alarm.minute, is24Hour)} · $status",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = {
            val detail =
                listOf(alarm.label, formatWearAlarmDays(alarm.daysMask))
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        colors = ChipDefaults.secondaryChipColors(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    )
}
