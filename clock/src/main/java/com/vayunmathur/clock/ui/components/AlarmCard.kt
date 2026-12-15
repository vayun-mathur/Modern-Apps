package com.vayunmathur.clock.ui.components

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.platform.AlarmActions
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.ExperimentalMaterial3ExpressiveApi
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.ToggleButton
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.library.util.localeWeekDayNumbers
import com.vayunmathur.library.util.localizedDayOfWeekNames
import kotlinx.datetime.LocalTime

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AlarmCard(
    backStack: NavBackStack<Route>,
    alarm: Alarm,
    is24Hour: Boolean,
    actions: AlarmActions,
    initialExpanded: Boolean = false,
) {
    var expanded by rememberSaveable(alarm.id, initialExpanded) { mutableStateOf(initialExpanded) }
    val focusManager = LocalFocusManager.current
    val formattedTime = formatAlarmTime(is24Hour, alarm.time)
    val alarmTargetLabel = if (alarm.name.isNotBlank()) "${alarm.name}, $formattedTime" else formattedTime
    val toggleDesc = stringResource(R.string.cd_toggle_alarm, alarmTargetLabel)
    val expandDesc = stringResource(if (expanded) R.string.cd_collapse_alarm else R.string.cd_expand_alarm)
    val editTimeLabel = stringResource(R.string.cd_edit_alarm_time)
    ResultEffect<LocalTime>("alarm_set_time_${alarm.id}") { actions.setTime(alarm, it) }
    Card(
        onClick = { backStack.add(Route.AlarmSetTimeDialog(alarm.id, alarm.time)) },
        modifier =
            Modifier.semantics {
                contentDescription = editTimeLabel
                onClick(label = editTimeLabel, action = null)
            },
        shape = MaterialTheme.shapes.extraLarge,
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (alarm.enabled) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
            ),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    if (alarm.name.isNotEmpty()) {
                        Text(
                            alarm.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        formattedTime,
                        style = MaterialTheme.typography.displayMedium,
                        color =
                            if (alarm.enabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = alarm.enabled,
                        onCheckedChange = { actions.setEnabled(alarm, it) },
                        modifier = Modifier.semantics { contentDescription = toggleDesc },
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton({ actions.delete(alarm) }) {
                        IconDelete()
                    }
                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.semantics { contentDescription = expandDesc },
                    ) {
                        IconChevronRight(modifier = Modifier.rotate(if (expanded) 90f else 0f))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val dayNames = localizedDayOfWeekNames(DateNameStyle.NARROW)
                val fullDayNames = localizedDayOfWeekNames(DateNameStyle.FULL)
                localeWeekDayNumbers().forEach { isoDay ->
                    val bit = isoDay % 7
                    val isSelected = alarm.days and (1 shl bit) != 0
                    val fullDay = fullDayNames[isoDay - 1]
                    ToggleButton(
                        checked = isSelected,
                        onCheckedChange = {
                            val newDays =
                                if (isSelected) alarm.days and (1 shl bit).inv() else alarm.days or (1 shl bit)
                            actions.setDays(alarm, newDays)
                        },
                        modifier =
                            Modifier
                                .heightIn(min = 48.dp)
                                .semantics { contentDescription = fullDay },
                    ) {
                        Text(dayNames[isoDay - 1])
                    }
                }
            }
            if (expanded) {
                Spacer(Modifier.height(12.dp))
                // Local editing state keyed on the alarm preserves cursor/selection across
                // Room updates and survives configuration changes via rememberSaveable.
                var labelState by rememberSaveable(alarm.id, stateSaver = TextFieldValue.Saver) {
                    mutableStateOf(TextFieldValue(alarm.name))
                }
                var labelFocused by remember(alarm.id) { mutableStateOf(false) }
                // Adopt external changes (e.g. assistant intent) when not editing.
                LaunchedEffect(alarm.name, labelFocused) {
                    if (!labelFocused && labelState.text != alarm.name) {
                        labelState = TextFieldValue(alarm.name, TextRange(alarm.name.length))
                    }
                }
                OutlinedTextField(
                    value = labelState,
                    onValueChange = {
                        labelState = it
                        if (it.text != alarm.name) actions.setName(alarm, it.text)
                    },
                    modifier = Modifier.fillMaxWidth().onFocusChanged { labelFocused = it.isFocused },
                    label = { Text(stringResource(R.string.field_label)) },
                    placeholder = { Text(stringResource(R.string.alarm_label_hint)) },
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                )
                Spacer(Modifier.height(12.dp))
                AlarmOptionControls(
                    ringtoneUri = alarm.ringtoneUri,
                    vibrate = alarm.vibrate,
                    snoozeMinutes = alarm.snoozeMinutes,
                    gradualVolumeSeconds = alarm.gradualVolumeSeconds,
                    onRingtoneClick = { actions.pickRingtone(alarm) },
                    onVibrateChange = { actions.setVibrate(alarm, it) },
                    onSnoozeChange = { actions.setSnoozeMinutes(alarm, it) },
                    onGradualChange = { actions.setGradualVolumeSeconds(alarm, it) },
                )
            }
        }
    }
}

fun formatAlarmTime(
    context: Context,
    time: LocalTime,
): String = formatAlarmTime(DateFormat.is24HourFormat(context), time)

fun formatAlarmTime(
    is24Hour: Boolean,
    time: LocalTime,
): String = DateString.time(time, is24Hour)
