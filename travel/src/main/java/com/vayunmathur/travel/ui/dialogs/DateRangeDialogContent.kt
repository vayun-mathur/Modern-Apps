package com.vayunmathur.travel.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.DatePickerDialog
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.travel.R
import com.vayunmathur.travel.ui.RangeCalendar
import kotlinx.datetime.LocalDate
import com.vayunmathur.library.ui.R as UiR

/** A picked date range, dispatched as the `DateRangeDialog` route's result. */
data class DateRangeSelection(val start: LocalDate, val end: LocalDate)

/**
 * Range-calendar content for the `DateRangeDialog` route: both dates are
 * picked together in [RangeCalendar] on a draft, so Cancel leaves the
 * caller's fields untouched. Dates are ISO `YYYY-MM-DD` ("" when unset);
 * [minDate] disables earlier days and [allowSameDay] = false requires the
 * end to be after the start (hotel nights).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateRangeDialogContent(
    startLabel: String,
    endLabel: String,
    start: String,
    end: String,
    minDate: String?,
    allowSameDay: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, LocalDate) -> Unit,
) {
    var draftStartIso by rememberSaveable(start, end) { mutableStateOf(start.toJavaDate()?.toString()) }
    var draftEndIso by rememberSaveable(start, end) { mutableStateOf(end.toJavaDate()?.toString()) }
    val draftStart = draftStartIso?.toJavaDate()
    val draftEnd = draftEndIso?.toJavaDate()
    val complete = draftStart != null && draftEnd != null
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val s = draftStart
                    val e = draftEnd
                    if (s != null && e != null) {
                        onConfirm(LocalDate.parse(s.toString()), LocalDate.parse(e.toString()))
                    }
                },
                enabled = complete,
            ) { Text(stringResource(UiR.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    ) {
        RangeCalendar(
            title = stringResource(R.string.select_dates),
            startLabel = startLabel,
            endLabel = endLabel,
            start = draftStart,
            end = draftEnd,
            onChange = { s, e ->
                draftStartIso = s?.toString()
                draftEndIso = e?.toString()
            },
            minDate = minDate?.toJavaDate() ?: java.time.LocalDate.now(),
            allowSameDay = allowSameDay,
        )
    }
}

private fun String.toJavaDate(): java.time.LocalDate? = runCatching { java.time.LocalDate.parse(this) }.getOrNull()
