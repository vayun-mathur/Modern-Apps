package com.vayunmathur.calendar.ui

import android.text.format.DateFormat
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.data.WearCalendarStore
import com.vayunmathur.calendar.domain.wearAgenda
import com.vayunmathur.calendar.domain.wearEventDay
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import kotlinx.coroutines.delay
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private const val MINUTE_MILLIS = 60_000L
private const val MIN_TICK_DELAY_MILLIS = 1_000L

/** Round-screen agenda: today's events first, then upcoming grouped by day. */
@Composable
fun WearAgendaScreen(store: WearCalendarStore, onOpenEvent: (WearCalendarEvent) -> Unit) {
    val snapshot by store.snapshot.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var zone by remember { mutableStateOf(TimeZone.currentSystemDefault()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = System.currentTimeMillis()
                nowMillis = now
                zone = TimeZone.currentSystemDefault()
                val nextMinuteDelay = MINUTE_MILLIS - (now % MINUTE_MILLIS)
                delay(nextMinuteDelay.coerceAtLeast(MIN_TICK_DELAY_MILLIS))
            }
        }
    }
    WearAgendaContent(
        snapshot = snapshot,
        nowMillis = nowMillis,
        zone = zone,
        is24Hour = DateFormat.is24HourFormat(context),
        onOpenEvent = onOpenEvent,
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
    zone: TimeZone = TimeZone.currentSystemDefault(),
    is24Hour: Boolean = false,
) {
    val agenda = remember(snapshot, nowMillis, zone) {
        wearAgenda(snapshot, nowMillis, zone)
    }
    val today = remember(nowMillis, zone) {
        Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
    }
    val allDayLabel = stringResource(R.string.wear_all_day)
    val listState = rememberScalingLazyListState()

    ScalingLazyColumn(state = listState) {
        item {
            Text(
                DateString.dateWeekdayNoYear(today),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        val unsynced = snapshot.generatedAtMillis == 0L && snapshot.events.isEmpty()
        val liveEmpty = agenda.today.isEmpty() && agenda.upcoming.isEmpty()
        if (unsynced) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else if (liveEmpty) {
            item {
                Text(
                    stringResource(R.string.wear_no_upcoming),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            if (agenda.today.isNotEmpty()) {
                item(key = "header:today") { WearDayHeader(day = today, today = today) }
                itemsIndexed(
                    agenda.today,
                    key = { index, event -> "today:${event.eventId}:${event.startMillis}:$index" },
                ) { _, event ->
                    WearEventRow(
                        event = event,
                        zone = zone,
                        is24Hour = is24Hour,
                        allDayLabel = allDayLabel,
                        onClick = { onOpenEvent(event) },
                    )
                }
            }
            agenda.upcoming.groupBy { wearEventDay(it, zone) }.forEach { (day, dayEvents) ->
                item(key = "day:$day") { WearDayHeader(day = day, today = today) }
                itemsIndexed(
                    dayEvents,
                    key = { index, event -> "day:$day:${event.eventId}:${event.startMillis}:$index" },
                ) { _, event ->
                    WearEventRow(
                        event = event,
                        zone = zone,
                        is24Hour = is24Hour,
                        allDayLabel = allDayLabel,
                        onClick = { onOpenEvent(event) },
                    )
                }
            }
            if (snapshot.truncated) {
                item(key = "truncated") {
                    Text(
                        stringResource(R.string.wear_truncated),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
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
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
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
private fun WearEventRow(
    event: WearCalendarEvent,
    zone: TimeZone,
    is24Hour: Boolean,
    allDayLabel: String,
    onClick: () -> Unit,
) {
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
        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                event.title.ifBlank { stringResource(R.string.no_title) },
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                formatWearEventTimeRange(event, zone, is24Hour, allDayLabel = allDayLabel),
                style = MaterialTheme.typography.caption2,
                color = MaterialTheme.colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (event.location.isNotBlank()) {
                Text(
                    event.location,
                    style = MaterialTheme.typography.caption2,
                    color = MaterialTheme.colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
