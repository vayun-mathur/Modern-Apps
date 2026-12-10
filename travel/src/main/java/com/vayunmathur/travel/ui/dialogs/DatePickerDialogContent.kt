package com.vayunmathur.travel.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.DatePicker
import com.vayunmathur.library.ui.DatePickerDialog
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberDatePickerState
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Single-date picker content for the `DatePickerDialog` route: a Material
 * date picker clamped to [minDate]/[maxDate] (ISO strings, null when
 * unbounded), starting from [initialDate] (empty when unset). Confirm
 * reports the picked [LocalDate]; dismiss/cancel report nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePickerDialogContent(
    initialDate: String,
    minDate: String?,
    maxDate: String?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
) {
    val minMillis = minDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?.atStartOfDayIn(TimeZone.UTC)?.toEpochMilliseconds()
    val maxMillis = maxDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?.atStartOfDayIn(TimeZone.UTC)?.toEpochMilliseconds()
    val selectable = object : com.vayunmathur.library.ui.SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long): Boolean =
            (minMillis == null || utcTimeMillis >= minMillis) &&
                (maxMillis == null || utcTimeMillis <= maxMillis)
    }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = runCatching { LocalDate.parse(initialDate) }
            .getOrNull()
            ?.atStartOfDayIn(TimeZone.UTC)
            ?.toEpochMilliseconds(),
        selectableDates = selectable,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { ms ->
                        onConfirm(Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date)
                    }
                },
                enabled = state.selectedDateMillis != null,
            ) { Text(stringResource(UiR.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    ) { DatePicker(state) }
}
