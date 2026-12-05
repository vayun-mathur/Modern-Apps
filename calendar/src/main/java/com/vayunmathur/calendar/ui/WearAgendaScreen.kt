package com.vayunmathur.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.data.WearCalendarStore
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import com.vayunmathur.calendar.domain.wearAgenda
import com.vayunmathur.calendar.domain.wearEventDay
import com.vayunmathur.calendar.sync.requestWearSync
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.char
import kotlinx.datetime.plus
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime

/** Round-screen agenda: today's events first, then upcoming grouped by day. */
@Composable
fun WearAgendaScreen(store: WearCalendarStore, onOpenEvent: (WearCalendarEvent) -> Unit) {
    val snapshot by store.snapshot.collectAsState()
    val context = LocalContext.current
    WearAgendaContent(
        snapshot = snapshot,
        nowMillis = System.currentTimeMillis(),
        onOpenEvent = onOpenEvent,
        onRequestSync = { requestWearSync(context) },
    )
}

/**
 * Stateless agenda body behind [WearAgendaScreen]: snapshot and instant are parameters,
 * so Compose previews (src/screenshotTest) render literal fixtures with no store or phone.
 *
 * Visual language mirrors the phone agenda Glance widget
 * (widget/CalendarGlanceWidget): a date title, per-day headings labelled
 * Today/Tomorrow/weekday-date, and flush event rows with a leading colour
 * bar, title over a time range, and location when present. The widget's
 * flat full-bleed rows are adapted to the round display as surface rows
 * with rounded corners inside the watch's safe horizontal inset, and the
 * generic Chip pills / centred section labels are dropped.
 */
@Composable
internal fun WearAgendaContent(
    snapshot: WearCalendarSnapshot,
    nowMillis: Long,
    onOpenEvent: (WearCalendarEvent) -> Unit,
    onRequestSync: suspend () -> Boolean,
) {
    val scope = rememberCoroutineScope()
    var syncNote by remember { mutableStateOf<String?>(null) }
    val requestedText = stringResource(R.string.wear_sync_requested)
    val noPhoneText = stringResource(R.string.wear_no_phone)
    val zone = remember { TimeZone.currentSystemDefault() }
    val agenda = remember(snapshot, nowMillis) {
        wearAgenda(snapshot, nowMillis, zone)
    }
    val today = remember(nowMillis, zone) {
        Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
    }
    val listState = rememberScalingLazyListState()

    ScalingLazyColumn(state = listState) {
        item {
            Text(
                DateString.dateWeekdayNoYear(today),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        syncNote?.let { note ->
            item {
                Text(
                    note,
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
        if (snapshot.events.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            if (agenda.today.isNotEmpty()) {
                item { WearDayHeader(day = today, today = today) }
                items(agenda.today, key = { "${it.eventId}:${it.startMillis}" }) { event ->
                    WearEventRow(event, zone, onClick = { onOpenEvent(event) })
                }
            }
            agenda.upcoming.groupBy { wearEventDay(it, zone) }.forEach { (day, dayEvents) ->
                item(key = "day:$day") { WearDayHeader(day = day, today = today) }
                items(dayEvents, key = { "${it.eventId}:${it.startMillis}" }) { event ->
                    WearEventRow(event, zone, onClick = { onOpenEvent(event) })
                }
            }
            if (snapshot.truncated) {
                item {
                    Text(
                        stringResource(R.string.wear_truncated),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }
        item {
            Chip(
                onClick = {
                    scope.launch {
                        syncNote = if (onRequestSync()) requestedText else noPhoneText
                    }
                },
                label = { Text(stringResource(R.string.wear_request_sync), maxLines = 1) },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}

/**
 * One day-group heading, mirroring the widget's DayHeader: left-aligned
 * medium-weight label, "Today"/"Tomorrow" for those days and the
 * weekday + date otherwise. Left alignment is inset for the round screen.
 */
@Composable
private fun WearDayHeader(day: LocalDate, today: LocalDate) {
    val text = when (day) {
        today -> stringResource(R.string.wear_today)
        today + DatePeriod(days = 1) -> stringResource(R.string.tomorrow)
        else -> DateString.dateWeekday(day)
    }
    Text(
        text,
        style = MaterialTheme.typography.body2.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colors.onSurface,
        modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 12.dp, top = 10.dp, bottom = 2.dp),
    )
}

/**
 * One tappable event row, mirroring the widget's CalendarEventRow: a flush
 * surface row with a 6dp leading colour bar in the calendar colour, the
 * title over its time range, and the location when present. Rounded
 * corners keep the row inside the round display's usable width.
 */
@Composable
private fun WearEventRow(event: WearCalendarEvent, zone: TimeZone, onClick: () -> Unit) {
    val barColor = if (event.color != 0) Color(event.color) else Color(0xFF808080.toInt())
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colors.surface)
            .clickable(onClick = onClick)
            .height(IntrinsicSize.Min),
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(barColor))
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                event.title,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface,
                maxLines = 1,
            )
            Text(
                formatWearEventTimeRange(event, zone),
                style = MaterialTheme.typography.caption2,
                color = MaterialTheme.colors.onSurfaceVariant,
                maxLines = 1,
            )
            if (event.location.isNotBlank()) {
                Text(
                    event.location,
                    style = MaterialTheme.typography.caption2,
                    color = MaterialTheme.colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

private val wearDayFormat = LocalDate.Format {
    monthName(MonthNames.ENGLISH_ABBREVIATED)
    char(' ')
    day()
}

/** "Nov 25" style day label. */
fun formatWearDay(date: LocalDate): String = date.format(wearDayFormat)

/** "All day" or "2:30 PM" for one event in [zone]. */
fun formatWearEventTime(event: WearCalendarEvent, zone: TimeZone): String {
    if (event.allDay) return "All day"
    val local = Instant.fromEpochMilliseconds(event.startMillis).toLocalDateTime(zone)
    val hour12 = if (local.hour % 12 == 0) 12 else local.hour % 12
    val minute = local.minute.toString().padStart(2, '0')
    val marker = if (local.hour < 12) "AM" else "PM"
    return "$hour12:$minute $marker"
}

/** "All day" or the widget-style "2:30 PM – 3:30 PM" range for one event in [zone]. */
fun formatWearEventTimeRange(event: WearCalendarEvent, zone: TimeZone): String {
    if (event.allDay) return "All day"
    val end = event.copy(startMillis = event.endMillis)
    return "${formatWearEventTime(event, zone)} – ${formatWearEventTime(end, zone)}"
}
