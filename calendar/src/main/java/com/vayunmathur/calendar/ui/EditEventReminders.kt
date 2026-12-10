package com.vayunmathur.calendar.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.Route
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack

@Composable
internal fun EditEventReminders(
    reminders: List<Int>,
    onReminders: (List<Int>) -> Unit,
    backStack: NavBackStack<Route>,
    customReminderKey: String,
) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
    // Reminders
    reminders.forEach { minutes ->
        Item(
            { IconSchedule() },
            { Text(reminderLabel(context, minutes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            {
                Text(
                    stringResource(UiR.string.remove),
                    Modifier.clickable { onReminders(reminders - minutes) }.padding(horizontal = 8.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            },
        )
    }
    var addReminderExpanded by remember { mutableStateOf(false) }
    val available = REMINDER_PRESETS.filter { it !in reminders }
    // The Custom option means the add row always has something to offer, even when
    // every preset is already selected.
    Item(
        { IconSchedule() },
        {
            Box {
                Text(
                    stringResource(R.string.add_reminder),
                    Modifier.fillMaxWidth().clickable { addReminderExpanded = true },
                )
                DropdownMenu(addReminderExpanded, { addReminderExpanded = false }) {
                    available.forEach { m ->
                        DropdownMenuItem(
                            text = { Text(reminderLabel(context, m)) },
                            onClick = {
                                addReminderExpanded = false
                                onReminders((reminders + m).sorted())
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.reminder_custom)) },
                        onClick = {
                            addReminderExpanded = false
                            backStack.add(Route.EditEvent.CustomReminderDialog(customReminderKey))
                        },
                    )
                }
            }
        },
    )
    }
}
