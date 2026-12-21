package com.vayunmathur.calendar.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.datetime.plus

@Composable
internal fun MonthWeekRow(
    modifier: Modifier,
    weekSunday: LocalDate,
    vEventsByID: Map<Long, Event>,
    calendars: Map<Long, Calendar>,
    onEventClick: (Instance) -> Unit,
    onDayClick: (LocalDate) -> Unit,
    onDayLongClick: (LocalDate) -> Unit,
    context: android.content.Context,
    viewingMonth: Int,
    allInstances: List<Instance>,
    today: LocalDate,
) {
    val weekDays = remember(weekSunday) { (0..6).map { weekSunday.plus(DatePeriod(days = it)) } }
    val spanLayout = remember(allInstances, weekDays) {
        computeSpanSegments(allInstances, weekDays, spanningBandOnly = true)
    }

    val outerHorizontalPad = 4.dp
    val gap = 4.dp
    val cellPadding = 4.dp
    val dayHeaderHeight = 24.dp
    val headerBottomGap = 2.dp
    val eventsTopOffset = cellPadding + dayHeaderHeight + headerBottomGap
    val density = LocalDensity.current
    val barHeight = with(density) { (12.sp.toDp() + 8.dp).coerceAtLeast(20.dp) }
    val laneSpacing = 2.dp
    val laneStep = barHeight + laneSpacing

    BoxWithConstraints(modifier.fillMaxWidth().clipToBounds()) {
        val gridWidth = (maxWidth - outerHorizontalPad * 2).coerceAtLeast(0.dp)
        val cellWidth = (gridWidth - gap * (weekDays.size - 1)) / weekDays.size
        val selectDateLabel = stringResource(R.string.a11y_select_date)
        val createEventLabel = stringResource(R.string.a11y_create_event_on_date)

        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = outerHorizontalPad),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            weekDays.forEachIndexed { colIndex, date ->
                val dayInstances = allInstances
                    .filter { !it.usesSpanningBand() && it.spanDays.firstOrNull() == date }
                    .sortedWith(compareBy({ it.startDateTime }, { it.id }))
                val isToday = date == today
                val isPartOfViewingMonth = date.month.number == viewingMonth
                val dayLabel = DateString.dateWeekday(date)
                val dayDesc = if (isToday) {
                    stringResource(R.string.a11y_day_today_format, dayLabel)
                } else {
                    dayLabel
                }
                val reservedTop = laneStep * spanLayout.columnTopLanes[colIndex]

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isToday) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            },
                        )
                        .combinedClickable(
                            onClickLabel = selectDateLabel,
                            onLongClickLabel = createEventLabel,
                            onClick = { onDayClick(date) },
                            onLongClick = { onDayLongClick(date) },
                        )
                        .padding(cellPadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.height(dayHeaderHeight), contentAlignment = Alignment.Center) {
                        if (isToday) {
                            Box(
                                Modifier
                                    .size(dayHeaderHeight)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .semantics(mergeDescendants = true) { contentDescription = dayDesc },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = date.day.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        } else {
                            Text(
                                text = date.day.toString(),
                                modifier = Modifier.semantics { contentDescription = dayDesc },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isPartOfViewingMonth) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                fontWeight = if (isPartOfViewingMonth) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                    Spacer(Modifier.height(headerBottomGap))
                    if (reservedTop > 0.dp) {
                        Spacer(Modifier.height(reservedTop))
                    }
                    dayInstances.forEach { instance ->
                        val ev = vEventsByID[instance.eventID]
                        SummaryEventItem(context, instance, ev, calendars, onEventClick, eventTitleMorphKey(instance, date))
                    }
                }
            }
        }

        if (spanLayout.segments.isNotEmpty()) {
            val noTitle = stringResource(R.string.no_title)
            val is24 = DateFormat.is24HourFormat(context)
            spanLayout.segments.forEach { segment ->
                val instance = segment.instance
                val ev = vEventsByID[instance.eventID]
                val eventColor = Color(resolveInstanceColor(instance, ev, calendars))
                val title = resolveInstanceTitle(instance, ev).ifEmpty { noTitle }
                val leadingTime = if (!instance.allDay && !segment.continuesFromPrevious) {
                    DateString.time(instance.startDateTime.time, is24)
                } else {
                    null
                }
                val leftEdge = if (segment.continuesFromPrevious) {
                    0.dp
                } else {
                    outerHorizontalPad + (cellWidth + gap) * segment.startCol + cellPadding
                }
                val rightEdge = if (segment.continuesToNext) {
                    maxWidth
                } else {
                    outerHorizontalPad + (cellWidth + gap) * segment.endCol + cellWidth - cellPadding
                }
                val barWidth = (rightEdge - leftEdge).coerceAtLeast(0.dp)
                val topOffset = eventsTopOffset + laneStep * segment.lane

                SpanningEventBar(
                    segment = segment,
                    content = SpanningEventBarContent(
                        title = title,
                        color = eventColor,
                        leadingTime = leadingTime,
                        titleSharedKey = eventTitleMorphKey(instance, weekDays[segment.startCol]),
                        fontSizeSp = 10f,
                        bold = true,
                    ),
                    onClick = { onEventClick(instance) },
                    modifier = Modifier
                        .offset(x = leftEdge, y = topOffset)
                        .width(barWidth)
                        .height(barHeight),
                )
            }
        }
    }
}
