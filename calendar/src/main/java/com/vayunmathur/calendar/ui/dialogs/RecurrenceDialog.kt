package com.vayunmathur.calendar.ui.dialogs
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.DateNameStyle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.calendar.domain.MAX_RRULE_COUNT
import com.vayunmathur.calendar.domain.RRule
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.domain.RecurrenceDates
import com.vayunmathur.calendar.domain.RecurrenceParams
import com.vayunmathur.calendar.Route
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.ResultEffect
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import com.vayunmathur.library.util.localizedMonthNames
import com.vayunmathur.library.util.localizedDayOfWeekNames
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number

private const val KEY_UNTIL = "RecurranceDialog.until"
private const val KEY_ADD_DATE = "RecurranceDialog.addDate"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurrenceDialog(
    backStack: NavBackStack<Route>,
    resultKey: String,
    startDate: LocalDate,
    initial: RecurrenceParams?,
    initialDates: List<LocalDate> = emptyList(),
) {
    val registry = LocalNavResultRegistry.current
    val scope = rememberCoroutineScope()

    // Two ways to repeat: a pattern (RRULE) or a hand-picked set of dates (RDATE). They are
    // mutually exclusive, so the dialog is a mode switch over one confirm button.
    var onDates by remember(startDate, initial, initialDates) { mutableStateOf(initialDates.isNotEmpty()) }
    var dates by remember(startDate, initial, initialDates) {
        mutableStateOf(initialDates.filter { it != startDate }.distinct().sorted())
    }

    ResultEffect<LocalDate>(KEY_ADD_DATE) { selected ->
        if (selected != startDate) dates = (dates + selected).distinct().sorted()
    }

    var freq by remember(startDate, initial) { mutableStateOf(initial?.freq ?: "days") }
    var intervalStr by remember(startDate, initial) { mutableStateOf((initial?.interval ?: 1).toString()) }
    var daysOfWeek by remember(startDate, initial) {
        mutableStateOf(initial?.daysOfWeek?.ifEmpty { listOf(startDate.dayOfWeek) } ?: listOf(startDate.dayOfWeek))
    }
    var endCondition by remember(startDate, initial) { mutableStateOf(initial?.endCondition ?: RRule.EndCondition.Never) }

    // Which "On..." preset is chosen for monthly / yearly. Every preset is derived
    // entirely from the start date, so we only need to remember which one is selected.
    var monthlyOption by remember(startDate, initial) { mutableIntStateOf(initial?.monthlyType ?: 0) }
    var yearlyOption by remember(startDate, initial) {
        mutableIntStateOf(
            when {
                !initial?.byWeekNo.isNullOrEmpty() -> 1
                !initial?.byYearDay.isNullOrEmpty() -> 2
                else -> 0
            }
        )
    }

    // listen for date picker result (used for the UNTIL end condition)
    ResultEffect<LocalDate>(KEY_UNTIL) { selected ->
        endCondition = RRule.EndCondition.Until(selected)
    }

    // Values derived from the chosen start date, used to label the preset options.
    val weekdayFull = localizedDayOfWeekNames(DateNameStyle.FULL)[startDate.dayOfWeek.isoDayNumber - 1]
    val nthOfMonth = ordinal((startDate.day - 1) / 7 + 1)
    val monthName = localizedMonthNames(DateNameStyle.FULL)[startDate.month.number - 1]

    val freqLabels = mapOf(
        "days" to stringResource(R.string.freq_days),
        "weeks" to stringResource(R.string.freq_weeks),
        "months" to stringResource(R.string.freq_months),
        "years" to stringResource(R.string.freq_years),
    )

    AlertDialog(
        onDismissRequest = { backStack.pop() },
        confirmButton = {
            Button(onClick = {
                if (onDates) {
                    scope.launch { registry.dispatchResult(resultKey, RecurrenceDates(dates)) }
                    backStack.pop()
                    return@Button
                }
                // Clamp before buildRRuleString(): 0/negative/unparseable fall back to 1 so the
                // provider never sees INTERVAL=0 (rejected/misbehaving).
                val interval = (intervalStr.toIntOrNull() ?: 1).coerceAtLeast(1)
                val rrule = buildRecurrenceRule(
                    freq, interval, endCondition, daysOfWeek, monthlyOption, yearlyOption, startDate, initial,
                )

                scope.launch { registry.dispatchResult(resultKey, rrule) }
                backStack.pop()
            }) { Text(stringResource(UiR.string.ok)) }
        },
        dismissButton = {
            Button(onClick = { backStack.pop() }) { Text(stringResource(UiR.string.cancel)) }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(8.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {

                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!onDates, { onDates = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                        Text(stringResource(R.string.repeat_mode_pattern), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    SegmentedButton(onDates, { onDates = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                        Text(stringResource(R.string.repeat_mode_dates), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                if (onDates) {
                    ChosenDates(
                        startDate = startDate,
                        dates = dates,
                        onRemove = { dates = dates - it },
                        onAdd = {
                            backStack.add(
                                Route.EditEvent.DatePickerDialog(
                                    KEY_ADD_DATE,
                                    dates.lastOrNull() ?: startDate,
                                    startDate,
                                )
                            )
                        },
                    )
                    return@Column
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.repeat))
                    var openDropdown by remember { mutableStateOf(false) }

                    Box(Modifier.weight(1f)) {
                        OutlinedTextField(
                            intervalStr,
                            { intervalStr = it.filter { c -> c.isDigit() } },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            prefix = {
                                Text(
                                    stringResource(R.string.every),
                                    Modifier.padding(end = 8.dp)
                                )
                            },
                            suffix = {
                                Text(
                                    stringResource(R.string.dropdown_freq_format, freqLabels[freq] ?: freq),
                                    Modifier.padding(start = 8.dp).clickable {
                                        openDropdown = true
                                    }
                                )
                            }
                        )
                        DropdownMenu(openDropdown, onDismissRequest = { openDropdown = false }) {
                            freqLabels.forEach { (f, label) ->
                                DropdownMenuItem({ Text(label) }, onClick = {
                                    freq = f
                                    openDropdown = false
                                })
                            }
                        }
                    }
                }

                if (freq == "weeks") {
                    Text(stringResource(R.string.on_days_of_week))
                    val dayOfWeekCircle = @Composable { d: DayOfWeek ->
                        Surface(Modifier.clickable {
                            daysOfWeek = if (daysOfWeek.contains(d)) daysOfWeek - d else daysOfWeek + d
                        }, color = if(d in daysOfWeek) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                            shape = CircleShape) {
                            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    localizedDayOfWeekNames(DateNameStyle.SHORT)[d.isoDayNumber - 1],
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DayOfWeek.entries.take(4).forEach {
                                dayOfWeekCircle(it)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DayOfWeek.entries.drop(4).forEach {
                                dayOfWeekCircle(it)
                            }
                        }
                    }
                }

                if (freq == "months") {
                    OnDropdown(
                        label = stringResource(R.string.on_label),
                        options = listOf(
                            stringResource(R.string.month_option_day_of_month, startDate.day),
                            stringResource(R.string.month_option_nth_weekday, nthOfMonth, weekdayFull),
                            stringResource(R.string.month_option_last_weekday, weekdayFull)
                        ),
                        selected = monthlyOption,
                        onSelect = { monthlyOption = it }
                    )
                }

                if (freq == "years") {
                    OnDropdown(
                        label = stringResource(R.string.on_label),
                        options = listOf(
                            stringResource(R.string.year_option_month_day, monthName, startDate.day),
                            stringResource(R.string.year_option_week, isoWeekNumber(startDate), weekdayFull),
                            stringResource(R.string.year_option_day_of_year, dayOfYear(startDate))
                        ),
                        selected = yearlyOption,
                        onSelect = { yearlyOption = it }
                    )
                }

                Text(stringResource(R.string.end))

                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(endCondition is RRule.EndCondition.Never, {endCondition = RRule.EndCondition.Never}, shape = SegmentedButtonDefaults.itemShape(0, 3)) {
                        Text(stringResource(R.string.never), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    SegmentedButton(endCondition is RRule.EndCondition.Count, {endCondition = RRule.EndCondition.Count(1)}, shape = SegmentedButtonDefaults.itemShape(1, 3)) {
                        Text(stringResource(R.string.count), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    SegmentedButton(endCondition is RRule.EndCondition.Until, {endCondition = RRule.EndCondition.Until(startDate)}, shape = SegmentedButtonDefaults.itemShape(2, 3)) {
                        Text(stringResource(R.string.until), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (endCondition is RRule.EndCondition.Count) {
                    var countStr by remember { mutableStateOf((endCondition as RRule.EndCondition.Count).count.toString()) }
                    OutlinedTextField(
                        countStr,
                        { new ->
                            val digits = new.filter { it.isDigit() }
                            val parsed = digits.toLongOrNull()
                            val clamped = parsed?.coerceIn(1L, MAX_RRULE_COUNT)
                            countStr = if (parsed != null && parsed > MAX_RRULE_COUNT) clamped.toString() else digits
                            endCondition = RRule.EndCondition.Count(clamped ?: 1L)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.count)) },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                    )
                }
                if(endCondition is RRule.EndCondition.Until) {
                    OutlinedTextField(
                        stringResource(R.string.until_date, DateString.dateWeekday((endCondition as RRule.EndCondition.Until).date)),
                        { },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        readOnly = true,
                        interactionSource = remember { MutableInteractionSource() }
                            .also { interactionSource ->
                                LaunchedEffect(interactionSource) {
                                    interactionSource.interactions.collect {
                                        if (it is PressInteraction.Release) {
                                            val current = endCondition as RRule.EndCondition.Until
                                            backStack.add(Route.EditEvent.DatePickerDialog(KEY_UNTIL, current.date, startDate))
                                        }
                                    }
                                }
                            }
                    )
                }
            }
        }
    )
}

