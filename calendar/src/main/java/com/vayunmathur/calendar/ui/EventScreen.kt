package com.vayunmathur.calendar.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.platform.describe
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.platform.EventActions
import com.vayunmathur.calendar.platform.EventUiState
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDescription
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import com.vayunmathur.library.ui.DateString

private sealed interface SingleEventLookup {
    data object Loading : SingleEventLookup

    data class Done(val event: com.vayunmathur.calendar.data.Event?) : SingleEventLookup
}

/** Binds [CalendarViewModel] to the stateless [EventScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventScreen(viewModel: CalendarViewModel, instance: Instance, backStack: NavBackStack<Route>) {
    val events by viewModel.events.collectAsStateWithLifecycle()
    val eventsLoaded by viewModel.eventsLoaded.collectAsStateWithLifecycle()
    val calendars by viewModel.calendars.collectAsStateWithLifecycle()

    val cachedEvent = events.find { it.id == instance.eventID }
    // When opened before the background full event load finishes (e.g. a fast tap or deep link),
    // fetch just this event by primary key so detail renders without flashing "Event not found".
    val lookupState by produceState<SingleEventLookup>(
        initialValue = if (cachedEvent != null || eventsLoaded) {
            SingleEventLookup.Done(cachedEvent)
        } else {
            SingleEventLookup.Loading
        },
        cachedEvent,
        eventsLoaded,
        instance.eventID,
    ) {
        value = when {
            cachedEvent != null -> SingleEventLookup.Done(cachedEvent)
            eventsLoaded -> SingleEventLookup.Done(null)
            else -> SingleEventLookup.Done(viewModel.loadEventById(instance.eventID))
        }
    }
    val event = cachedEvent ?: (lookupState as? SingleEventLookup.Done)?.event
    val calendar = event?.let { ev -> calendars.find { it.id == ev.calendarID } }
    val messenger = rememberMessenger()
    val calendarNotFoundMessage = stringResource(R.string.calendar_not_found)
    if (event == null) {
        val stillLoading = !eventsLoaded && lookupState is SingleEventLookup.Loading
        AppScaffold(
            title = "",
            isRefreshing = stillLoading,
            refreshEnabled = false,
            onNavigateBack = { backStack.pop() },
        ) { paddingValues ->
            if (!stillLoading) {
                EmptyState(
                    title = stringResource(R.string.event_not_found),
                    modifier = Modifier.fillMaxSize().padding(paddingValues),
                )
            }
        }
        return
    }
    if (calendar == null) {
        // The event outlived its calendar (delete-while-viewing, sync race): say so on the
        // snackbar rather than crashing on `!!`, and keep the detail readable.
        LaunchedEffect(event.id) { messenger.show(calendarNotFoundMessage) }
    }
    // Unmodifiable fallback for a vanished calendar. The detail can't edit while its
    // calendar is gone anyway; this keeps the stateless screen's non-null contract.
    val resolvedCalendar = calendar ?: com.vayunmathur.calendar.data.Calendar(
        id = event.calendarID,
        accountName = "",
        displayName = calendarNotFoundMessage,
        color = 0xFF808080.toInt(),
        accessLevel = 0,
        visible = false,
    )

    EventScreen(
        state = EventUiState(
            event = event,
            calendar = resolvedCalendar,
            instance = instance,
        ),
        // Deleting is the ViewModel's; navigating is the binder's.
        actions = object : EventActions by viewModel {
            override fun closeEvent() {
                backStack.pop()
            }

            override fun editEvent(eventId: Long) {
                backStack.add(Route.EditEvent(eventId, instanceId = instance.id))
            }
        },
    )
}

/**
 * The event detail screen, with no dependency on the ViewModel so it can be rendered from
 * a `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventScreen(state: EventUiState, actions: EventActions) {
    val event = state.event
    val calendar = state.calendar
    val instance = state.instance

    val context = LocalContext.current
    val openLocationLabel = stringResource(R.string.open_location_in_navigation)
    val noAppFoundMessage = stringResource(UiR.string.no_app_found)

    val isEditable = calendar.canModify
    var showDeleteMenu by remember { mutableStateOf(false) }

    DetailScaffold(
        title = "",
        onNavigateBack = actions::closeEvent,
        actions = {
            // New/unsynced rows have no id yet: without one there is nothing to
            // edit or delete, so the row hides its actions instead of crashing.
            val eventId = event.id
            if (isEditable && eventId != null) {
                IconButton({
                    actions.editEvent(eventId)
                }) {
                    IconEdit()
                }
                Box {
                    IconButton({
                        if (event.isRecurring) {
                            // Recurring event - show dropdown menu
                            showDeleteMenu = true
                        } else {
                            // Non-recurring event - delete directly
                            actions.deleteEventSeries(eventId)
                            actions.closeEvent()
                        }
                    }) {
                        IconDelete()
                    }
                    DropdownMenu(
                        expanded = showDeleteMenu,
                        onDismissRequest = { showDeleteMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete_this_event)) },
                            onClick = {
                                showDeleteMenu = false
                                actions.deleteEventInstance(eventId, instance.begin)
                                actions.closeEvent()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete_all_events)) },
                            onClick = {
                                showDeleteMenu = false
                                actions.deleteEventSeries(eventId)
                                actions.closeEvent()
                            }
                        )
                    }
                }
            }
        },
    ) {
            ListItem({
                Text(
                    event.title.ifEmpty { stringResource(R.string.no_title) },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .sharedText("calendar-event-title-${instance.id}")
                        .semantics { heading() },
                )
            }, supportingContent = {
                Column {
                    Text(calendar.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(dateRangeString(context, instance.startDateTimeDisplay.date, instance.endDateTimeDisplay.date, instance.startDateTimeDisplay.time, instance.endDateTimeDisplay.time, instance.allDay))
                    (event.rrule ?: instance.rrule)?.let { Text(it.describe(context)) }
                    if (event.rdate.isNotEmpty()) {
                        Text(
                            androidx.compose.ui.res.pluralStringResource(
                                R.plurals.repeat_dates_summary,
                                event.rdate.size + 1,
                                event.rdate.size + 1,
                            )
                        )
                    }
                }
            }, leadingContent = {
                Box(Modifier.size(24.dp).background(Color(event.color ?: calendar.color), RoundedCornerShape(4.dp)))
            })
            if(event.description.isNotBlank()) ListItem({
                Text(com.vayunmathur.library.util.parseMarkdown(event.description, showMarkers = false))
            }, leadingContent = {
                IconDescription()
            })
            if (event.reminders.isNotEmpty()) ListItem({
                Text(event.reminders.sorted().joinToString(", ") { reminderLabel(context, it) })
            }, leadingContent = {
                IconSchedule()
            }, supportingContent = {
                Text(stringResource(R.string.reminders))
            })
            if (event.location.isNotBlank()) ListItem(
                { Text(event.location, modifier = Modifier.sharedText("calendar-event-location-${event.id}")) },
                Modifier.clickable(onClickLabel = openLocationLabel) {
                    val intent = Intent(
                        Intent.ACTION_VIEW,
                        // "geo:0,0?q=<text>" lets any installed maps/navigation
                        // app (Google Maps, Waze, our own maps app, etc.)
                        // resolve the address. Wrap with chooser so user can
                        // pick if multiple are installed.
                        "geo:0,0?q=${Uri.encode(event.location)}".toUri(),
                    )
                    val chooser = Intent.createChooser(intent, openLocationLabel)
                    ExternalIntents.launch(context, chooser, noAppFoundMessage)
                },
                leadingContent = { IconGlobe() },
            )
    }
}

fun dateRangeString(context: Context, startDate: LocalDate, endDate: LocalDate, startTime: LocalTime, endTime: LocalTime, allDay: Boolean, includeDate: Boolean = true): String {
    return if(allDay) {
        // Callers pass the stored exclusive end (midnight after the last
        // covered day), so the last day a user sees is the day before it.
        // Showing the exclusive end itself read one day too long for every
        // multi-day all-day event (detail screen, agenda, widget, import).
        val lastDate = if (endDate > startDate && endTime == LocalTime(0, 0)) {
            endDate.minus(DatePeriod(days = 1))
        } else if (endDate < startDate) {
            startDate
        } else {
            endDate
        }
        if (lastDate == startDate) {
            if (includeDate) DateString.dateWeekday(startDate) else context.getString(R.string.all_day)
        } else {
            context.getString(R.string.date_range_format, DateString.dateWeekday(startDate), DateString.dateWeekday(lastDate))
        }
    } else {
        val is24 = DateFormat.is24HourFormat(context)
        if(startDate == endDate) {
            if (includeDate) {
                context.getString(R.string.date_time_range_format, DateString.dateWeekday(startDate), DateString.time(startTime, is24), DateString.time(endTime, is24))
            } else {
                context.getString(R.string.date_range_format, DateString.time(startTime, is24), DateString.time(endTime, is24))
            }
        } else {
            context.getString(R.string.full_date_time_range_format, DateString.dateWeekday(startDate), DateString.time(startTime, is24), DateString.dateWeekday(endDate), DateString.time(endTime, is24))
        }
    }
}
