package com.vayunmathur.calendar.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedDayOfWeekNames
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.LocalDate
import com.vayunmathur.library.ui.R as UiR

/**
 * The picked dates, newest edit last. The event's own start date is always the first occurrence and
 * cannot be removed here — moving it means changing the event's date.
 */
@Composable
internal fun ChosenDates(
    startDate: LocalDate,
    dates: List<LocalDate>,
    onRemove: (LocalDate) -> Unit,
    onAdd: () -> Unit,
) {
    Text(stringResource(R.string.repeat_on_dates))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.repeat_date_first, DateString.dateWeekday(startDate)),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        dates.forEach { date ->
            val dateText = DateString.dateWeekday(date)
            val removeDesc = stringResource(R.string.a11y_remove_date_format, dateText)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    dateText,
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clickable(role = Role.Button) { onRemove(date) }
                        .semantics { contentDescription = removeDesc }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(UiR.string.remove),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
    Button(onClick = onAdd) { Text(stringResource(R.string.repeat_add_date)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OnDropdown(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = options.getOrElse(selected) { options.firstOrNull() ?: "" },
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },
            trailingIcon = { Text("▼") },
            interactionSource = remember { MutableInteractionSource() }.also { src ->
                LaunchedEffect(src) {
                    src.interactions.collect { if (it is PressInteraction.Release) open = true }
                }
            }
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, opt ->
                DropdownMenuItem({ Text(opt) }, onClick = {
                    onSelect(i)
                    open = false
                })
            }
        }
    }
}

@Composable
internal fun WeekdayToggleGrid(
    daysOfWeek: List<DayOfWeek>,
    onToggle: (DayOfWeek, Boolean) -> Unit,
) {
    val fullDayNames = localizedDayOfWeekNames(DateNameStyle.FULL)
    val shortDayNames = localizedDayOfWeekNames(DateNameStyle.SHORT)
    val circle = @Composable { d: DayOfWeek ->
        val isSelected = d in daysOfWeek
        val fullName = fullDayNames[d.isoDayNumber - 1]
        Surface(
            modifier = Modifier
                .toggleable(
                    value = isSelected,
                    role = Role.Checkbox,
                    onValueChange = { checked -> onToggle(d, checked) },
                )
                .semantics { contentDescription = fullName },
            color = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
            shape = CircleShape,
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Text(
                    shortDayNames[d.isoDayNumber - 1],
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DayOfWeek.entries.take(4).forEach { circle(it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DayOfWeek.entries.drop(4).forEach { circle(it) }
        }
    }
}
