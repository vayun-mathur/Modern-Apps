package com.vayunmathur.clock.ui.dialogs

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.platform.AlarmScheduler
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberTimePickerState
import com.vayunmathur.library.util.NavBackStack
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import com.vayunmathur.library.ui.R as UiR

@Composable
fun NewAlarmDialog(
    backStack: NavBackStack<Route>,
    clockViewModel: ClockViewModel,
    initialHour: Int?,
    initialMinutes: Int?,
    initialMessage: String?,
    initialDays: ArrayList<Int>?,
) {
    val context = LocalContext.current
    val nowTime =
        Clock.System
            .now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .time
    NewAlarmDialogContent(
        initialHour = initialHour ?: nowTime.hour,
        initialMinute = initialMinutes ?: nowTime.minute,
        initialMessage = initialMessage,
        is24Hour = DateFormat.is24HourFormat(context),
        onDismiss = { backStack.pop() },
        onConfirm = { name, time ->
            var daysMask = 0
            // Only Calendar.SUNDAY..SATURDAY (1..7) are weekdays;
            // other values arriving via the SET_ALARM intent are ignored.
            initialDays?.forEach { day ->
                if (day in 1..7) daysMask = daysMask or (1 shl (day - 1))
            }
            val newAlarm = clockViewModel.buildDefaultAlarm(time, name, daysMask)
            clockViewModel.upsert(newAlarm) { id ->
                AlarmScheduler.schedule(context, newAlarm.copy(id = id))
            }
            backStack.pop()
        },
    )
}

/**
 * The new-alarm dialog itself, stateless apart from the label field
 * (dialog-local input, like a rename field): the initial time, label and
 * 24-hour mode are passed in and the confirmed label plus picked time are
 * reported through a callback, so the dialog renders identically from the
 * route entry (in [NewAlarmDialog], which supplies the current time when the
 * route carries none) or from literal fixtures (the `src/screenshotTest`
 * capture for `Route.NewAlarmDialog`). Building, persisting and scheduling
 * the alarm stay in [NewAlarmDialog].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewAlarmDialogContent(
    initialHour: Int,
    initialMinute: Int,
    initialMessage: String?,
    is24Hour: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (name: String, time: LocalTime) -> Unit,
) {
    var nameState by rememberSaveable(initialMessage, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initialMessage ?: ""))
    }
    val focusManager = LocalFocusManager.current
    val timePickerState =
        rememberTimePickerState(
            initialHour = initialHour,
            initialMinute = initialMinute,
            is24Hour = is24Hour,
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.label_alarm)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.field_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    OutlinedTextField(
                        value = nameState,
                        onValueChange = { nameState = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.alarm_label_hint)) },
                        singleLine = true,
                        keyboardOptions =
                            KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Done,
                            ),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    )
                }
                TimePicker(state = timePickerState)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(nameState.text.trim(), LocalTime(timePickerState.hour, timePickerState.minute))
                },
            ) {
                Text(stringResource(UiR.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}
