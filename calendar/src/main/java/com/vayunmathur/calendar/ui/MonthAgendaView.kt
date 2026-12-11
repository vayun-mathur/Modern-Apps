package com.vayunmathur.calendar.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.VerticalDivider
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

private val MONTH_AGENDA_SIDE_BY_SIDE_MIN_WIDTH = 600.dp

/**
 * Month + Agenda combined view (#780, as its own layout rather than editing Month).
 * Stacks Month over Agenda on narrow panes and places them side by side on wide panes.
 */
@Composable
fun MonthAgendaView(
    context: Context,
    events: List<Event>,
    calendars: Map<Long, Calendar>,
    calendarVisibility: Map<Long, Boolean>,
    today: LocalDate,
    dateViewing: LocalDate,
    loadInstances: suspend (Instant, Instant) -> List<Instance>,
    onEventClick: (Instance) -> Unit,
    onDayClick: (LocalDate) -> Unit,
    onDayLongClick: (LocalDate) -> Unit,
    onDateViewingChanged: (LocalDate) -> Unit,
    previewInstances: List<Instance>? = null,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= MONTH_AGENDA_SIDE_BY_SIDE_MIN_WIDTH) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1.2f).fillMaxHeight()) {
                    MonthCalendarView(
                        context,
                        events,
                        calendars,
                        calendarVisibility,
                        today,
                        dateViewing,
                        loadInstances,
                        onEventClick = onEventClick,
                        onDayClick = onDayClick,
                        onDayLongClick = onDayLongClick,
                        onDateViewingChanged = onDateViewingChanged,
                        previewInstances = previewInstances,
                    )
                }
                VerticalDivider(Modifier.fillMaxHeight())
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    AgendaView(
                        context,
                        events,
                        calendars,
                        calendarVisibility,
                        today,
                        dateViewing,
                        loadInstances,
                        onEventClick = onEventClick,
                        onDateViewingChanged = onDateViewingChanged,
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    MonthCalendarView(
                        context,
                        events,
                        calendars,
                        calendarVisibility,
                        today,
                        dateViewing,
                        loadInstances,
                        onEventClick = onEventClick,
                        onDayClick = onDayClick,
                        onDayLongClick = onDayLongClick,
                        onDateViewingChanged = onDateViewingChanged,
                        previewInstances = previewInstances,
                    )
                }
                HorizontalDivider()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AgendaView(
                        context,
                        events,
                        calendars,
                        calendarVisibility,
                        today,
                        dateViewing,
                        loadInstances,
                        onEventClick = onEventClick,
                        onDateViewingChanged = onDateViewingChanged,
                    )
                }
            }
        }
    }
}
