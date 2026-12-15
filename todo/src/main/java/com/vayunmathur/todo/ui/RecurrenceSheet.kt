package com.vayunmathur.todo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalBottomSheet
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.todo.R
import com.vayunmathur.todo.domain.Recurrence
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.isoDayNumber
import java.time.format.TextStyle

private enum class Unit4 { DAYS, WEEKS, MONTHS, YEARS }

private val DayOfWeekSetSaver = Saver<Set<DayOfWeek>, IntArray>(
    save = { set -> set.map { it.ordinal }.toIntArray() },
    restore = { arr -> arr.toList().mapNotNull { DayOfWeek.entries.getOrNull(it) }.toSet() },
)

/** Preset repeats plus a custom editor (interval, unit, weekdays, last day, from completion). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecurrenceSheet(
    current: Recurrence?,
    onSet: (Recurrence) -> Unit,
    onDismiss: () -> Unit,
    initialCustom: Boolean = false,
) {
    var custom by rememberSaveable { mutableStateOf(initialCustom) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        if (!custom) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                Text(
                    stringResource(R.string.repeat_how_often),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
                )
                val weekdays = Recurrence.Weekly(1, DayOfWeek.entries.take(WORKDAYS).toSet())
                val presets = listOf(
                    Recurrence.Daily(),
                    weekdays,
                    Recurrence.Weekly(),
                    Recurrence.Monthly(),
                    Recurrence.Yearly(),
                )
                presets.forEach { preset ->
                    ListItem(
                        headlineContent = {
                            Text(
                                if (preset == weekdays) stringResource(R.string.weekdays) else recurrenceLabel(preset),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = if (preset == current) ({ IconCheck() }) else null,
                        modifier = Modifier.clickable { onSet(preset) },
                    )
                }
                ListItem(
                    headlineContent = {
                        Text(stringResource(R.string.custom), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    supportingContent = current?.takeIf { it !in presets }?.let {
                        { Text(recurrenceLabel(it), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    },
                    modifier = Modifier.clickable { custom = true },
                )
            }
        } else {
            CustomRecurrence(current, onSet)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomRecurrence(current: Recurrence?, onSet: (Recurrence) -> Unit) {
    var interval by rememberSaveable(current) { mutableStateOf((current?.interval ?: 1).toString()) }
    var unit by rememberSaveable(current) {
        mutableStateOf(
            when (current) {
                is Recurrence.Weekly -> Unit4.WEEKS
                is Recurrence.Monthly -> Unit4.MONTHS
                is Recurrence.Yearly -> Unit4.YEARS
                else -> Unit4.DAYS
            },
        )
    }
    var days by rememberSaveable(current, stateSaver = DayOfWeekSetSaver) {
        mutableStateOf((current as? Recurrence.Weekly)?.days.orEmpty())
    }
    var lastDay by rememberSaveable(current) {
        mutableStateOf((current as? Recurrence.Monthly)?.dayOfMonth == Recurrence.LAST_DAY)
    }
    var fromCompletion by rememberSaveable(current) { mutableStateOf(current is Recurrence.AfterCompletion) }
    val parsedInterval = interval.toIntOrNull()?.takeIf { it >= 1 }
    val n = (parsedInterval ?: 1).coerceIn(1, MAX_INTERVAL)

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.every))
            OutlinedTextField(
                value = interval,
                onValueChange = { interval = it.filter(Char::isDigit).take(3) },
                modifier = Modifier.width(80.dp),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Unit4.entries.forEach { u ->
                FilterChip(
                    selected = unit == u,
                    onClick = { unit = u },
                    label = { Text(stringResource(unitLabel(u))) },
                )
            }
        }
        if (unit == Unit4.WEEKS && !fromCompletion) {
            val locale = LocalConfiguration.current.locales[0]
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DayOfWeek.entries.forEach { d ->
                    val javaDay = java.time.DayOfWeek.of(d.isoDayNumber)
                    val fullName = javaDay.getDisplayName(TextStyle.FULL, locale)
                    FilterChip(
                        selected = d in days,
                        onClick = { days = if (d in days) days - d else days + d },
                        modifier = Modifier.semantics { contentDescription = fullName },
                        label = { Text(javaDay.getDisplayName(TextStyle.NARROW, locale)) },
                    )
                }
            }
        }
        if (unit == Unit4.MONTHS) SwitchRow(stringResource(R.string.last_day_of_month), lastDay) { lastDay = it }
        if (unit == Unit4.DAYS || unit == Unit4.WEEKS) {
            SwitchRow(stringResource(R.string.from_completion), fromCompletion) { fromCompletion = it }
        }
        Button(
            enabled = parsedInterval != null,
            onClick = {
                onSet(
                    when {
                        fromCompletion && unit == Unit4.DAYS -> Recurrence.AfterCompletion(n)
                        fromCompletion && unit == Unit4.WEEKS ->
                            Recurrence.AfterCompletion((n * DAYS_PER_WEEK).coerceAtMost(MAX_INTERVAL))
                        unit == Unit4.DAYS -> Recurrence.Daily(n)
                        unit == Unit4.WEEKS -> Recurrence.Weekly(n, days)
                        // Preserve an explicit anchor day (e.g. 31, pinned when a
                        // clamped monthly task rolled forward): this form has no
                        // day picker, so re-saving must not drop it back to null.
                        // When the user turns off "Last day of month", clear LAST_DAY.
                        unit == Unit4.MONTHS -> Recurrence.Monthly(
                            n,
                            if (lastDay) {
                                Recurrence.LAST_DAY
                            } else {
                                (current as? Recurrence.Monthly)?.dayOfMonth?.takeIf { it != Recurrence.LAST_DAY }
                            },
                        )
                        // Likewise preserve a pinned yearly anchor (Feb 29): this
                        // form has no month/day picker, so re-saving must not drop it.
                        else -> (current as? Recurrence.Yearly)?.let { Recurrence.Yearly(n, it.month, it.dayOfMonth) }
                            ?: Recurrence.Yearly(n)
                    },
                )
            },
        ) { Text(stringResource(R.string.done_action)) }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

private fun unitLabel(u: Unit4) = when (u) {
    Unit4.DAYS -> R.string.unit_days
    Unit4.WEEKS -> R.string.unit_weeks
    Unit4.MONTHS -> R.string.unit_months
    Unit4.YEARS -> R.string.unit_years
}

private const val WORKDAYS = 5
private const val DAYS_PER_WEEK = 7
private const val MAX_INTERVAL = 999
