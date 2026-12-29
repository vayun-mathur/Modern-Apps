package com.vayunmathur.health.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.data.RepeatUnit
import com.vayunmathur.health.platform.HealthChartData
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.MultiCategoryPicker
import com.vayunmathur.library.ui.SettingsExposedSelectRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.ToggleButton
import com.vayunmathur.library.ui.rememberIs24Hour
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localeWeekDayNumbers
import com.vayunmathur.library.util.localizedDayOfWeekNames
import kotlinx.datetime.LocalTime
import java.util.Locale

/**
 * The dosage timing, edited inline on the medication form.
 *
 * This timing belongs to the medication record itself, not to its reminders:
 * reminders are just a toggle elsewhere on the form and fire per this timing
 * until the medication's planned end date.
 *
 * Everything here writes straight into the ViewModel draft rather than into `remember`, because the
 * form is disposed whenever a picker opens over it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DosageTimingSection(
    draft: MedicalViewModel.MedicationDraft,
    onEdit: ((MedicalViewModel.MedicationDraft) -> MedicalViewModel.MedicationDraft) -> Unit,
    onPickTime: (index: Int) -> Unit,
    modifier: Modifier = Modifier,
    locale: Locale = HealthChartData.localeFrom(LocalConfiguration.current),
) {
    // Chips in a field, the same control the contacts app uses for categories — except that tapping
    // it opens the time picker rather than a menu, since a time of day does not come from a fixed
    // list. Tapping a chip removes that time.
    val is24Hour = rememberIs24Hour()
    MultiCategoryPicker(
        label = stringResource(R.string.dose_times),
        selected = draft.times,
        itemLabel = { seconds -> DateString.time(LocalTime.fromSecondOfDay(seconds), is24Hour) },
        onAddClick = { onPickTime(draft.times.size) },
        onRemove = { seconds ->
            // Never let the last one go: a timing with no times can never fire, and an empty
            // field would read as a bug rather than a choice.
            if (draft.times.size > 1) {
                onEdit { d -> d.copy(times = d.times - seconds) }
            }
        },
        modifier = modifier.padding(top = 8.dp),
    )

    val unitLabels =
        mapOf(
            RepeatUnit.Daily to stringResource(R.string.repeat_days),
            RepeatUnit.Weekly to stringResource(R.string.repeat_weeks),
        )
    LabeledTextField(
        value = draft.interval.toString(),
        onValueChange = { text ->
            val parsed = text.filter { it.isDigit() }.take(3).toIntOrNull() ?: 1
            onEdit { it.copy(interval = parsed.coerceIn(1, 365)) }
        },
        label = stringResource(R.string.repeat_every),
        keyboardType = KeyboardType.Number,
    )
    SettingsExposedSelectRow(
        label = stringResource(R.string.repeat_every),
        selected = draft.repeatUnit,
        options = RepeatUnit.entries,
        itemLabel = { unitLabels.getValue(it) },
        onSelect = { unit -> onEdit { it.copy(repeatUnit = unit) } },
    )

    if (draft.repeatUnit == RepeatUnit.Weekly) {
        Text(
            stringResource(R.string.on_these_days),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        val initials =
            listOf(
                R.string.day_initial_sunday,
                R.string.day_initial_monday,
                R.string.day_initial_tuesday,
                R.string.day_initial_wednesday,
                R.string.day_initial_thursday,
                R.string.day_initial_friday,
                R.string.day_initial_saturday,
            )
        val fullDayNames = localizedDayOfWeekNames(DateNameStyle.FULL, locale)
        // Display toggles in the locale's week order (e.g. Sun..Sat, Mon..Sun, Sat..Fri) while
        // keeping DoseSchedule's persisted bitmask contract intact (bit 0 = Sunday, 1 = Mon..6 = Sat).
        val orderedIsoDays = localeWeekDayNumbers(locale)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            orderedIsoDays.forEach { isoDay ->
                val bit = isoDay % HealthChartData.DAYS_PER_WEEK
                val label = initials[bit]
                val selected = (draft.daysOfWeek and (1 shl bit)) != 0
                val dayDescription = fullDayNames[isoDay - 1]
                ToggleButton(
                    checked = selected,
                    onCheckedChange = {
                        onEdit { it.copy(daysOfWeek = it.daysOfWeek xor (1 shl bit)) }
                    },
                    modifier =
                        Modifier
                            .weight(1f)
                            .semantics { contentDescription = dayDescription },
                ) { Text(stringResource(label)) }
            }
        }
    }
}
