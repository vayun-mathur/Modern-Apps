package com.vayunmathur.notes.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DatePicker
import com.vayunmathur.library.ui.DatePickerDialog
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SelectableDates
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberDatePickerState
import com.vayunmathur.notes.R
import com.vayunmathur.notes.domain.clampJournalDate
import com.vayunmathur.notes.domain.formatJournalIso
import com.vayunmathur.notes.domain.isSelectableJournalDate
import com.vayunmathur.notes.domain.journalMinDate
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Builds a [SelectableDates] restricting selection strictly to `[journalMinDate(maxDate), maxDate]`. */
@OptIn(ExperimentalMaterial3Api::class)
internal fun journalSelectableDates(maxDate: LocalDate): SelectableDates {
    val minDate = journalMinDate(maxDate)
    return object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long): Boolean {
            val date =
                Instant
                    .fromEpochMilliseconds(utcTimeMillis)
                    .toLocalDateTime(TimeZone.UTC)
                    .date
            return isSelectableJournalDate(date, maxDate)
        }

        override fun isSelectableYear(year: Int): Boolean = year in minDate.year..maxDate.year
    }
}

/**
 * Calendar-style Material 3 date picker dialog for the daily journal, restricting
 * selection strictly to [maxDate] (today) and past dates within the journal window.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JournalDatePickerDialog(
    initialDate: LocalDate,
    maxDate: LocalDate,
    entryDates: Set<String>,
    onSelectDate: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val clampedInitial = clampJournalDate(initialDate, maxDate)
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = clampedInitial.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
            selectableDates = journalSelectableDates(maxDate),
        )
    val selectedDate =
        state.selectedDateMillis?.let { millis ->
            Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date
        }
    val canConfirm = selectedDate != null && isSelectableJournalDate(selectedDate, maxDate)
    val hasSavedEntry = selectedDate != null && formatJournalIso(selectedDate) in entryDates

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                onClick = {
                    val picked = selectedDate ?: return@Button
                    if (isSelectableJournalDate(picked, maxDate)) {
                        onSelectDate(picked)
                    }
                },
                enabled = canConfirm,
            ) {
                Text(stringResource(R.string.journal_go_to_date))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onSelectDate(maxDate) }) {
                    Text(stringResource(R.string.journal_today))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    ) {
        Column {
            if (hasSavedEntry) {
                Text(
                    text = stringResource(R.string.journal_entry_saved),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
                )
            }
            DatePicker(
                state = state,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}
