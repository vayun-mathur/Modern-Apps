package com.vayunmathur.travel.ui

import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import com.vayunmathur.library.ui.DateString
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.IconCalendar
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.travel.Route

/**
 * A read-only field that pushes the `DatePickerDialog` route on tap. [value]
 * is an ISO `YYYY-MM-DD` string (empty when unset); the picked date returns
 * through the nav result registry under [resultKey] and is reported to
 * [onDate] as an ISO string. [minDate]/[maxDate] optionally clamp selection
 * (e.g. no past dates, return not before depart); dates outside the range
 * are disabled in the picker.
 */
@Composable
fun DateField(
    label: String,
    value: String,
    onDate: (String) -> Unit,
    backStack: NavBackStack<Route>,
    resultKey: String,
    modifier: Modifier = Modifier,
    dateFormat: (LocalDate) -> String = DateString::dateWeekdayNoYear,
    minDate: LocalDate? = null,
    maxDate: LocalDate? = null,
) {
    val currentOnDate by rememberUpdatedState(onDate)
    ResultEffect<LocalDate>(resultKey) { picked -> currentOnDate(picked.toString()) }
    val display = if (value.isBlank()) "" else runCatching {
        dateFormat(LocalDate.parse(value))
    }.getOrDefault(value)

    DateFieldBox(
        label,
        display,
        onClick = {
            backStack.add(
                Route.DatePickerDialog(
                    key = resultKey,
                    initialDate = value,
                    minDate = minDate?.toString(),
                    maxDate = maxDate?.toString(),
                )
            )
        },
        modifier = modifier,
    )
}

/**
 * The tappable date field itself: a normal (not disabled-looking) read-only
 * text field with a calendar icon; the overlay takes the tap so the field
 * never focuses or raises the keyboard.
 */
@Composable
internal fun DateFieldBox(label: String, display: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier) {
        OutlinedTextField(
            value = display,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            leadingIcon = { IconCalendar() },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val fieldDesc = if (display.isBlank()) label else "$label: $display"
        Box(
            Modifier
                .matchParentSize()
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = fieldDesc },
        )
    }
}

/** ISO `YYYY-MM-DD` → UTC midnight millis (null when blank/invalid). */
internal fun isoToUtcMillis(iso: String): Long? =
    runCatching { LocalDate.parse(iso) }.getOrNull()?.atStartOfDayIn(TimeZone.UTC)?.toEpochMilliseconds()

/** UTC midnight millis → ISO `YYYY-MM-DD`. */
internal fun utcMillisToIso(ms: Long): String =
    Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date.toString()

/** The calendar date of [instant] in [zone] (pure, for tests). */
fun todayIn(zone: TimeZone, instant: Instant): LocalDate = instant.toLocalDateTime(zone).date

/**
 * Today in the device's local zone as a [LocalDate], for clamping pickers to
 * no-past-dates. Departure/check-in dates are calendar dates, so "today" is
 * the traveller's local date — not the UTC date, which is already tomorrow
 * in the evening west of UTC (and still yesterday in the morning east of it).
 */
fun todayLocal(): LocalDate = todayIn(TimeZone.currentSystemDefault(), Clock.System.now())

