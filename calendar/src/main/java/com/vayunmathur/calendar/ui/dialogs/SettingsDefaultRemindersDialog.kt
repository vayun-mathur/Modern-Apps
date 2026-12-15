package com.vayunmathur.calendar.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.ui.IntSetSaver
import com.vayunmathur.calendar.ui.REMINDER_PRESETS
import com.vayunmathur.calendar.ui.reminderLabel
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDefaultRemindersDialog(viewModel: CalendarViewModel, backStack: NavBackStack<Route>, calendarId: Long) {
    val calendars by viewModel.calendars.collectAsStateWithLifecycle()
    val cal = calendars.find { it.id == calendarId }
    if (cal == null || !cal.canModify) {
        LaunchedEffect(calendarId, cal?.canModify) { backStack.pop() }
        return
    }
    SettingsDefaultRemindersDialogContent(
        calendarId = calendarId,
        calendarName = cal.displayName,
        initialSelected = viewModel.getDefaultReminders(calendarId).toSet(),
        onSave = { reminders, applyToExisting ->
            viewModel.setDefaultReminders(calendarId, reminders, applyToExisting)
            backStack.pop()
        },
        onDismiss = { backStack.pop() },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsDefaultRemindersDialogContent(
    calendarId: Long,
    calendarName: String,
    initialSelected: Set<Int>,
    onSave: (List<Int>, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current

    var selected by rememberSaveable(calendarId, stateSaver = IntSetSaver) {
        mutableStateOf(initialSelected)
    }
    var applyToExisting by rememberSaveable(calendarId) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.default_reminders)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.default_reminders_description, calendarName),
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                REMINDER_PRESETS.forEach { minutes ->
                    val checked = minutes in selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = checked,
                                role = Role.Checkbox,
                                onValueChange = { isChecked ->
                                    selected = if (isChecked) selected + minutes else selected - minutes
                                },
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                        )
                        Text(
                            reminderLabel(context, minutes),
                            Modifier.weight(1f).padding(start = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = applyToExisting,
                            role = Role.Switch,
                            onValueChange = { applyToExisting = it },
                        )
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.apply_to_existing_events), Modifier.weight(1f))
                    Switch(applyToExisting, onCheckedChange = null)
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(selected.toList(), applyToExisting) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
