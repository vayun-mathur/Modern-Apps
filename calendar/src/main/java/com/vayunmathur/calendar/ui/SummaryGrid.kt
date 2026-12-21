package com.vayunmathur.calendar.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.VerticalDivider
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

@Composable
fun SummaryGrid(
    context: android.content.Context,
    instances: List<Instance>,
    vEventsByID: Map<Long, Event>,
    calendars: Map<Long, Calendar>,
    weekDays: List<LocalDate>,
    onEventClick: (Instance) -> Unit,
) {
    if (weekDays.isEmpty()) return

    val today = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }
    val spanLayout =
        remember(instances, weekDays) {
            computeSpanSegments(instances, weekDays, spanningBandOnly = true)
        }

    val cellPadding = 2.dp
    val dividerWidth = 1.dp
    val density = LocalDensity.current
    val barHeight = with(density) { (12.sp.toDp() + 8.dp).coerceAtLeast(20.dp) }
    val laneSpacing = 2.dp
    val laneStep = barHeight + laneSpacing

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gridWidth = maxWidth
        val colWidth = (gridWidth - dividerWidth * (weekDays.size - 1)) / weekDays.size
        val minGridHeight = (maxHeight - 8.dp).coerceAtLeast(0.dp)

        Box(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    weekDays.forEachIndexed { index, day ->
                        val dayInstances =
                            instances
                                .filter { !it.usesSpanningBand() && it.spanDays.firstOrNull() == day }
                                .sortedWith(compareBy({ it.startDateTime }, { it.id }))
                        val isToday = day == today
                        val reservedTop = laneStep * spanLayout.columnTopLanes[index]
                        Column(
                            Modifier
                                .weight(1f)
                                .heightIn(min = minGridHeight)
                                .fillMaxHeight()
                                .background(
                                    if (isToday) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                                    } else {
                                        Color.Transparent
                                    },
                                ).padding(cellPadding),
                        ) {
                            if (reservedTop > 0.dp) {
                                Spacer(Modifier.height(reservedTop))
                            }
                            dayInstances.forEach { instance ->
                                val ev = vEventsByID[instance.eventID]
                                SummaryEventItem(
                                    context,
                                    instance,
                                    ev,
                                    calendars,
                                    onEventClick,
                                    eventTitleMorphKey(instance, day),
                                )
                            }
                        }
                        if (index < weekDays.size - 1) {
                            VerticalDivider(modifier = Modifier.fillMaxHeight())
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
                        val leadingTime =
                            if (!instance.allDay && !segment.continuesFromPrevious) {
                                DateString.time(instance.startDateTime.time, is24)
                            } else {
                                null
                            }
                        val leftEdge =
                            if (segment.continuesFromPrevious) {
                                0.dp
                            } else {
                                (colWidth + dividerWidth) * segment.startCol + cellPadding
                            }
                        val rightEdge =
                            if (segment.continuesToNext) {
                                gridWidth
                            } else {
                                (colWidth + dividerWidth) * segment.endCol + colWidth - cellPadding
                            }
                        val barWidth = (rightEdge - leftEdge).coerceAtLeast(0.dp)
                        val topOffset = cellPadding + laneStep * segment.lane

                        SpanningEventBar(
                            segment = segment,
                            content =
                                SpanningEventBarContent(
                                    title = title,
                                    color = eventColor,
                                    leadingTime = leadingTime,
                                    titleSharedKey = eventTitleMorphKey(instance, weekDays[segment.startCol]),
                                    fontSizeSp = 10f,
                                    bold = true,
                                ),
                            onClick = { onEventClick(instance) },
                            modifier =
                                Modifier
                                    .offset(x = leftEdge, y = topOffset)
                                    .width(barWidth)
                                    .height(barHeight),
                        )
                    }
                }
            }
        }
    }
}
