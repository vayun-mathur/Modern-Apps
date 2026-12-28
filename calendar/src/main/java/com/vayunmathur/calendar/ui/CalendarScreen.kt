package com.vayunmathur.calendar.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.platform.CalendarActions
import com.vayunmathur.calendar.platform.CalendarUiState
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconToday
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.library.util.localizedMonthNames
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import kotlin.time.Clock

private val SIDEBAR_MIN_PANE_WIDTH = 720.dp
private val SIDEBAR_WIDTH = 228.dp

/** Binds [CalendarViewModel] to the stateless [CalendarScreen]. */
@Composable
fun CalendarScreen(
    viewModel: CalendarViewModel,
    backStack: NavBackStack<Route>,
) {
    val events by viewModel.events.collectAsStateWithLifecycle()
    val calendarsList by viewModel.calendars.collectAsStateWithLifecycle()
    val calendars = remember(calendarsList) { calendarsList.associateBy { it.id } }
    val calendarVisibility by viewModel.calendarVisibility.collectAsStateWithLifecycle()
    val currentLayout by viewModel.currentLayout.collectAsStateWithLifecycle()
    val dateViewing by viewModel.selectedDate.collectAsStateWithLifecycle()
    val today = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }

    ResultEffect<LocalDate>("GotoDate") { result ->
        viewModel.setSelectedDate(result)
    }

    CalendarScreen(
        state =
            CalendarUiState(
                layout = currentLayout,
                dateViewing = dateViewing,
                today = today,
                events = events,
                calendars = calendars,
                calendarVisibility = calendarVisibility,
            ),
        actions =
            object : CalendarActions by viewModel {
                override fun openDatePicker(date: LocalDate) {
                    backStack.add(Route.Calendar.GotoDialog(date))
                }

                override fun openSettings() {
                    backStack.add(Route.Settings)
                }

                override fun openEvent(instance: Instance) {
                    viewModel.setLastViewedDate(dateViewing)
                    if (backStack.last() is Route.Event || backStack.last() is Route.EditEvent) {
                        backStack.setLast(Route.Event(instance))
                    } else {
                        backStack.add(Route.Event(instance))
                    }
                }

                override fun createEvent() {
                    viewModel.setLastViewedDate(dateViewing)
                    if (backStack.last() is Route.Event || backStack.last() is Route.EditEvent) {
                        backStack.setLast(Route.EditEvent(null))
                    } else {
                        backStack.add(Route.EditEvent(null))
                    }
                }

                override fun createEventOn(date: LocalDate) {
                    viewModel.setLastViewedDate(dateViewing)
                    val tz = TimeZone.currentSystemDefault()
                    val nowTime =
                        Clock.System
                            .now()
                            .toLocalDateTime(tz)
                            .time
                    val begin = date.atTime(nowTime.hour, 0).toInstant(tz).toEpochMilliseconds()
                    if (backStack.last() is Route.Event || backStack.last() is Route.EditEvent) {
                        backStack.setLast(Route.EditEvent(null, beginTime = begin))
                    } else {
                        backStack.add(Route.EditEvent(null, beginTime = begin))
                    }
                }
            },
    )
}

/**
 * The calendar screen, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    state: CalendarUiState,
    actions: CalendarActions,
) {
    val context = LocalContext.current
    val expandedWindow = isExpandedWidth()

    AppScaffold(
        title = {
            val headerTitle =
                if (state.layout == CalendarViewModel.CalendarLayout.Year) {
                    state.dateViewing.year.toString()
                } else {
                    val mon = localizedMonthNames(DateNameStyle.SHORT)[state.dateViewing.month.number - 1]
                    stringResource(R.string.month_year_format, mon, state.dateViewing.year)
                }
            val goToDateDesc = stringResource(R.string.a11y_go_to_date_format, headerTitle)
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { actions.openDatePicker(state.dateViewing) }
                    .semantics(mergeDescendants = true) { contentDescription = goToDateDesc },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    headerTitle,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconArrowDropDown()
            }
        },
        actions = {
            var showLayoutMenu by remember { mutableStateOf(false) }
            val layoutPretty = stringResource(state.layout.prettyNameRes)
            val layoutDesc = stringResource(R.string.a11y_calendar_view_format, layoutPretty)
            Box {
                TextButton(
                    onClick = { showLayoutMenu = true },
                    modifier = Modifier.semantics { contentDescription = layoutDesc },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(state.layout.shortNameRes),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                        IconArrowDropDown(tint = MaterialTheme.colorScheme.primary)
                    }
                }
                DropdownMenu(expanded = showLayoutMenu, onDismissRequest = { showLayoutMenu = false }) {
                    CalendarViewModel.CalendarLayout.entries.forEach { layout ->
                        DropdownMenuItem(
                            text = { Text(stringResource(layout.prettyNameRes)) },
                            onClick = {
                                actions.setLayout(layout)
                                showLayoutMenu = false
                            },
                        )
                    }
                }
            }

            IconButton({ actions.setSelectedDate(state.today) }) {
                IconToday()
            }

            IconButton({ actions.openSettings() }) {
                IconSettings()
            }
        },
        floatingActionButton = {
            FloatingActionButton({ actions.createEvent() }) {
                IconAdd()
            }
        },
    ) { innerPadding ->
        BoxWithConstraints(Modifier.padding(innerPadding).fillMaxSize()) {
            if (expandedWindow && maxWidth >= SIDEBAR_MIN_PANE_WIDTH) {
                Row(Modifier.fillMaxSize()) {
                    CalendarWideSidebar(state, actions, Modifier.width(SIDEBAR_WIDTH).fillMaxHeight())
                    VerticalDivider(Modifier.fillMaxHeight())
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        CalendarBodyContent(context, state, actions)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    CalendarBodyContent(context, state, actions)
                }
            }
        }
    }
}

@Composable
private fun CalendarBodyContent(
    context: android.content.Context,
    state: CalendarUiState,
    actions: CalendarActions,
) {
    when (state.layout) {
        CalendarViewModel.CalendarLayout.Agenda ->
            AgendaView(
                context,
                state.events,
                state.calendars,
                state.calendarVisibility,
                state.today,
                state.dateViewing,
                actions::visibleInstances,
                onEventClick = { actions.openEvent(it) },
                onDateViewingChanged = { actions.setSelectedDate(it) },
            )
        CalendarViewModel.CalendarLayout.Month ->
            MonthCalendarView(
                context,
                state.events,
                state.calendars,
                state.calendarVisibility,
                state.today,
                state.dateViewing,
                actions::visibleInstances,
                onEventClick = { actions.openEvent(it) },
                onDayClick = { actions.setSelectedDate(it) },
                onDayLongClick = { actions.createEventOn(it) },
                onDateViewingChanged = { actions.setSelectedDate(it) },
                previewInstances = state.previewInstances,
            )
        CalendarViewModel.CalendarLayout.MonthAgenda ->
            MonthAgendaView(
                context,
                state.events,
                state.calendars,
                state.calendarVisibility,
                state.today,
                state.dateViewing,
                actions::visibleInstances,
                onEventClick = { actions.openEvent(it) },
                onDayClick = { actions.setSelectedDate(it) },
                onDayLongClick = { actions.createEventOn(it) },
                onDateViewingChanged = { actions.setSelectedDate(it) },
                previewInstances = state.previewInstances,
            )
        CalendarViewModel.CalendarLayout.Year ->
            CalendarYearView(
                context = context,
                events = state.events,
                calendars = state.calendars,
                calendarVisibility = state.calendarVisibility,
                today = state.today,
                dateViewing = state.dateViewing,
                loadInstances = actions::visibleInstances,
                onMonthClick = { targetDate ->
                    actions.setSelectedDate(targetDate)
                    actions.setLayout(CalendarViewModel.CalendarLayout.Month)
                },
                onDateViewingChanged = { actions.setSelectedDate(it) },
                previewInstances = state.previewInstances,
            )
        else -> {
            CalendarPagerView(
                context,
                state.layout,
                state.today,
                state.dateViewing,
                state.events,
                state.calendars,
                state.calendarVisibility,
                actions::visibleInstances,
                onEventClick = { actions.openEvent(it) },
                onDateViewingChanged = { actions.setSelectedDate(it) },
                previewInstances = state.previewInstances,
            )
        }
    }
}
