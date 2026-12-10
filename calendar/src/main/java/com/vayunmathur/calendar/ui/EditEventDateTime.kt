package com.vayunmathur.calendar.ui

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.domain.RRule
import com.vayunmathur.calendar.domain.RecurrenceParams
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import com.vayunmathur.library.ui.R as UiR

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
    Column(Modifier.fillMaxWidth()) {
    Item(
        { IconSchedule() },
        { Text(stringResource(R.string.all_day)) },
        { Switch(allDay, onAllDay) }
    )

    // Recurrence selector
    val repeats = rruleObj != null || rdateObj.isNotEmpty()
    Item(
        { /* icon placeholder */ },
        {
            Text(
                if (!repeats) stringResource(R.string.does_not_repeat) else repeatSummary.ifBlank { stringResource(R.string.repeats) },
                Modifier.fillMaxWidth().clickable {
                    val initial = RecurrenceParams.fromRRule(rruleObj)
                    backStack.add(Route.EditEvent.RecurrenceDialog(recurrenceKey, startDate, initial, rdateObj))
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        {
            if (repeats) {
                Text(
                    stringResource(UiR.string.remove),
                    Modifier.clickable { onRecurrence(null, emptyList()) }.padding(horizontal = 8.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
    )

    Item(
        {},
        {
            Text(
                DateString.dateWeekday(startDate),
                Modifier.fillMaxWidth().clickable {
                    backStack.add(Route.EditEvent.DatePickerDialog(startDateKey, startDate))
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        {
            if (!allDay) {
                Text(
                    DateString.time(startTime, DateFormat.is24HourFormat(context)),
                    Modifier.clickable {
                        backStack.add(Route.EditEvent.TimePickerDialog(startTimeKey, startTime, null))
                    }.padding(horizontal = 8.dp, vertical = 4.dp),
                    maxLines = 1,
                )
            }
        },
    )
    Item(
        {},
        {
            Text(
                DateString.dateWeekday(endDate),
                Modifier.fillMaxWidth().clickable {
                    backStack.add(Route.EditEvent.DatePickerDialog(endDateKey, endDate, startDate))
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        {
            if (!allDay) {
                Text(
                    DateString.time(endTime, DateFormat.is24HourFormat(context)),
                    Modifier.clickable {
                        val minTime = if (endDate == startDate) startTime else null
                        backStack.add(Route.EditEvent.TimePickerDialog(endTimeKey, endTime, minTime))
                    }.padding(horizontal = 8.dp, vertical = 4.dp),
                    maxLines = 1,
                )
            }
        },
    )

    if (!allDay) {
        Item(
            { Box(modifier = Modifier.size(24.dp).background(Color.Transparent)) { IconGlobe() } },
            {
                Text(
                    timezone,
                    Modifier.fillMaxWidth().clickable { backStack.add(Route.EditEvent.TimezonePickerDialog(timezoneKey)) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
    }
    }
}
