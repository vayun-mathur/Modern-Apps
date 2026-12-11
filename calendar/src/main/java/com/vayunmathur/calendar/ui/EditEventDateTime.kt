package com.vayunmathur.calendar.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.domain.RRule
import com.vayunmathur.calendar.domain.RecurrenceParams
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

@Composable
internal fun EditEventDateTimeSection(
    allDay: Boolean,
    onAllDay: (Boolean) -> Unit,
    startDate: LocalDate,
    endDate: LocalDate,
    startTime: LocalTime,
    endTime: LocalTime,
    timezone: String,
    rruleObj: RRule?,
    rdateObj: List<LocalDate>,
    repeatSummary: String,
    onRecurrence: (RRule?, List<LocalDate>) -> Unit,
    backStack: NavBackStack<Route>,
    startDateKey: String,
    endDateKey: String,
    startTimeKey: String,
    endTimeKey: String,
    recurrenceKey: String,
    timezoneKey: String,
) {
    val context = LocalContext.current
    val is24Hour = DateFormat.is24HourFormat(context)
    val startDateText = DateString.dateWeekday(startDate)
    val endDateText = DateString.dateWeekday(endDate)
    val startTimeText = DateString.time(startTime, is24Hour)
    val endTimeText = DateString.time(endTime, is24Hour)

    val startDateDesc = stringResource(R.string.a11y_start_date_format, startDateText)
    val endDateDesc = stringResource(R.string.a11y_end_date_format, endDateText)
    val startTimeDesc = stringResource(R.string.a11y_start_time_format, startTimeText)
    val endTimeDesc = stringResource(R.string.a11y_end_time_format, endTimeText)
    val timezoneDesc = stringResource(R.string.a11y_timezone_format, timezone)
    val removeRecurrenceDesc = stringResource(R.string.a11y_remove_recurrence)

    Column(Modifier.fillMaxWidth()) {
        Item(
            { IconSchedule() },
            { Text(stringResource(R.string.all_day)) },
            { Switch(allDay, onAllDay) },
        )

        // Recurrence selector
        val repeats = rruleObj != null || rdateObj.isNotEmpty()
        Item(
            { /* icon placeholder */ },
            {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(role = Role.Button) {
                            val initial = RecurrenceParams.fromRRule(rruleObj)
                            backStack.add(
                                Route.EditEvent.RecurrenceDialog(recurrenceKey, startDate, initial, rdateObj),
                            )
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        if (!repeats) {
                            stringResource(R.string.does_not_repeat)
                        } else {
                            repeatSummary.ifBlank { stringResource(R.string.repeats) }
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            {
                if (repeats) {
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clickable(role = Role.Button) { onRecurrence(null, emptyList()) }
                            .semantics { contentDescription = removeRecurrenceDesc }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(UiR.string.remove),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
        )

        Item(
            {},
            {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(role = Role.Button) {
                            backStack.add(Route.EditEvent.DatePickerDialog(startDateKey, startDate))
                        }
                        .semantics(mergeDescendants = true) { contentDescription = startDateDesc },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        startDateText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            {
                if (!allDay) {
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clickable(role = Role.Button) {
                                backStack.add(Route.EditEvent.TimePickerDialog(startTimeKey, startTime, null))
                            }
                            .semantics(mergeDescendants = true) { contentDescription = startTimeDesc }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(startTimeText, maxLines = 1)
                    }
                }
            },
        )
        Item(
            {},
            {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(role = Role.Button) {
                            backStack.add(Route.EditEvent.DatePickerDialog(endDateKey, endDate, startDate))
                        }
                        .semantics(mergeDescendants = true) { contentDescription = endDateDesc },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        endDateText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            {
                if (!allDay) {
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clickable(role = Role.Button) {
                                val minTime = if (endDate == startDate) startTime else null
                                backStack.add(Route.EditEvent.TimePickerDialog(endTimeKey, endTime, minTime))
                            }
                            .semantics(mergeDescendants = true) { contentDescription = endTimeDesc }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(endTimeText, maxLines = 1)
                    }
                }
            },
        )

        if (!allDay) {
            Item(
                { Box(modifier = Modifier.size(24.dp).background(Color.Transparent)) { IconGlobe() } },
                {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(role = Role.Button) {
                                backStack.add(Route.EditEvent.TimezonePickerDialog(timezoneKey))
                            }
                            .semantics(mergeDescendants = true) { contentDescription = timezoneDesc },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            timezone,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )
        }
    }
}
