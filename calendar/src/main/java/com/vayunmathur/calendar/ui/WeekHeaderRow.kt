package com.vayunmathur.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedDayOfWeekNames
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.todayIn
import kotlin.time.Clock

@Composable
internal fun WeekHeader(
    weekDays: List<LocalDate>,
    leadingGutter: Boolean,
) {
    val today = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }
    Row(modifier = Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        if (leadingGutter) Spacer(Modifier.width(HourGutterWidth))
        weekDays.forEach { d ->
            val isToday = d == today
            val dayLabel = DateString.dateWeekday(d)
            val dayDesc =
                if (isToday) {
                    stringResource(R.string.a11y_day_today_format, dayLabel)
                } else {
                    dayLabel
                }
            Column(
                Modifier
                    .weight(1f)
                    .then(
                        if (isToday) {
                            Modifier.background(
                                MaterialTheme.colorScheme.primaryContainer,
                                RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
                            )
                        } else {
                            Modifier
                        },
                    ).semantics(mergeDescendants = true) { contentDescription = dayDesc },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    localizedDayOfWeekNames(DateNameStyle.SHORT)[d.dayOfWeek.isoDayNumber - 1],
                    Modifier,
                    if (isToday) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
                Text(
                    d.day.toString(),
                    fontWeight = FontWeight.Bold,
                    color = if (isToday) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
internal fun AllDayRow(
    allDayByDate: Map<LocalDate, List<Instance>>,
    events: Map<Long, Event>,
    calendars: Map<Long, Calendar>,
    weekDays: List<LocalDate>,
    onEventClick: (Instance) -> Unit,
) {
    if (weekDays.isEmpty()) return

    val allDayInstances =
        remember(allDayByDate, weekDays) {
            weekDays
                .flatMap { allDayByDate[it].orEmpty() }
                .distinctBy { Triple(it.id, it.eventID, it.begin) }
        }
    val spanLayout =
        remember(allDayInstances, weekDays) {
            computeSpanSegments(allDayInstances, weekDays, spanningBandOnly = false)
        }

    val gap = 4.dp
    val daysStart = HourGutterWidth + gap
    val density = LocalDensity.current
    val barHeight = with(density) { (14.sp.toDp() + 12.dp).coerceAtLeast(28.dp) }
    val laneSpacing = 4.dp
    val laneStep = barHeight + laneSpacing
    val totalHeight = laneStep * spanLayout.laneCount.coerceAtLeast(1)

    BoxWithConstraints(Modifier.fillMaxWidth().height(totalHeight)) {
        val colCount = weekDays.size
        val daysWidth = (maxWidth - daysStart).coerceAtLeast(0.dp)
        val colWidth = (daysWidth - gap * (colCount - 1)) / colCount

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = daysStart),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            weekDays.indices.forEach { colIndex ->
                if (spanLayout.columnTopLanes[colIndex] == 0) {
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .height(barHeight)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }

        val noTitle = stringResource(R.string.no_title)
        val allDayLabel = stringResource(R.string.all_day)
        spanLayout.segments.forEach { segment ->
            val instance = segment.instance
            val ev = events[instance.eventID]
            val eventColor = Color(resolveInstanceColor(instance, ev, calendars))
            val title = resolveInstanceTitle(instance, ev).ifEmpty { noTitle }
            val titleKey = eventTitleMorphKey(instance, weekDays[segment.startCol])
            val leftEdge =
                if (segment.continuesFromPrevious) {
                    0.dp
                } else {
                    daysStart + (colWidth + gap) * segment.startCol
                }
            val rightEdge =
                if (segment.continuesToNext) {
                    maxWidth
                } else {
                    daysStart + (colWidth + gap) * segment.endCol + colWidth
                }
            val barWidth = (rightEdge - leftEdge).coerceAtLeast(0.dp)

            SpanningEventBar(
                segment = segment,
                content =
                    SpanningEventBarContent(
                        title = title,
                        color = eventColor,
                        contentDescription = "$title, $allDayLabel",
                        titleSharedKey = titleKey,
                        fontSizeSp = 12f,
                        bold = false,
                    ),
                onClick = { onEventClick(instance) },
                modifier =
                    Modifier
                        .offset(x = leftEdge, y = laneStep * segment.lane)
                        .width(barWidth)
                        .height(barHeight),
            )
        }
    }
}
