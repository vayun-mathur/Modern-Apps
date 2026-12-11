package com.vayunmathur.calendar.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.Route
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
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
            val label = reminderLabel(context, minutes)
            val removeDesc = stringResource(R.string.a11y_remove_reminder_format, label)
            Item(
                { IconSchedule() },
                { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                {
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clickable(role = Role.Button) { onReminders(reminders - minutes) }
                            .semantics { contentDescription = removeDesc }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(UiR.string.remove),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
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
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(role = Role.Button) { addReminderExpanded = true },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(stringResource(R.string.add_reminder))
                    }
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
