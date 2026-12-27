package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.ui.dialogs.DateRangeSelection
import kotlinx.datetime.LocalDate

/**
 * Two side-by-side date fields (e.g. Depart / Return, Check-in / Check-out)
 * that push the `DateRangeDialog` route: tap either to pick both dates at
 * once in its range calendar. Values are ISO `YYYY-MM-DD` ("" when unset);
 * dates before [minDate] are disabled. [allowSameDay] = false requires the
 * end to be after the start (hotel nights). The picked range returns through
 * the nav result registry under [resultKey].
 */
@Composable
fun DateRangeFields(
    startLabel: String,
    endLabel: String,
    start: String,
    end: String,
    onRange: (start: String, end: String) -> Unit,
    backStack: NavBackStack<Route>,
    resultKey: String,
    modifier: Modifier = Modifier,
    minDate: LocalDate? = null,
    allowSameDay: Boolean = true,
) {
    val currentOnRange by rememberUpdatedState(onRange)
    ResultEffect<DateRangeSelection>(resultKey) { picked ->
        currentOnRange(picked.start.toString(), picked.end.toString())
    }
    val display = { iso: String ->
        runCatching { DateString.dateWeekdayNoYear(LocalDate.parse(iso)) }.getOrDefault(iso)
    }
    val openPicker = {
        backStack.add(
            Route.DateRangeDialog(
                key = resultKey,
                startLabel = startLabel,
                endLabel = endLabel,
                start = start,
                end = end,
                minDate = minDate?.toString(),
                allowSameDay = allowSameDay,
            )
        )
    }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DateFieldBox(startLabel, display(start), onClick = openPicker, modifier = Modifier.weight(1f))
        DateFieldBox(endLabel, display(end), onClick = openPicker, modifier = Modifier.weight(1f))
    }
}
