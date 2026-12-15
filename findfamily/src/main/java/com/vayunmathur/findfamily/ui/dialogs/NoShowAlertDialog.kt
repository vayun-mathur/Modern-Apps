package com.vayunmathur.findfamily.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DatePicker
import com.vayunmathur.library.ui.DatePickerDialog
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExposedDropdownMenuDefaults
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TimePicker
import com.vayunmathur.library.ui.rememberDatePickerState
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.platform.PersonActions
import java.time.Instant as JavaInstant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.time.Instant

/**
 * No-show watch dialog for one person (issue 702): pick the expected place
 * (a saved waypoint, or any location update), the expected date/time, and a
 * grace period. Saving calls [PersonActions.setNoShowAlert], which persists
 * the row and schedules its one-shot check.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoShowAlertDialog(
    user: User,
    waypoints: List<Waypoint>,
    actions: PersonActions,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        NoShowAlertContent(user = user, waypoints = waypoints, actions = actions, onDismiss = onDismiss)
    }
}

/** Stateless no-show dialog content: dialog-local picker state stays inside the content. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoShowAlertContent(
    user: User,
    waypoints: List<Waypoint>,
    actions: PersonActions,
    onDismiss: () -> Unit,
    initialGraceMinutes: Int = 30,
) {
    val namedWaypoints = remember(waypoints) { waypoints.filter { it.name.isNotBlank() } }
    var waypointId: Long? by rememberSaveable { mutableStateOf(null) }
    var placeExpanded by rememberSaveable { mutableStateOf(false) }
    var dateMillis: Long? by rememberSaveable { mutableStateOf(null) }
    var hour: Int? by rememberSaveable { mutableStateOf(null) }
    var minute: Int? by rememberSaveable { mutableStateOf(null) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showTimePicker by rememberSaveable { mutableStateOf(false) }
    var graceExpanded by rememberSaveable { mutableStateOf(false) }
    var graceMinutes by rememberSaveable { mutableIntStateOf(initialGraceMinutes) }
    val messenger = rememberMessenger()

    val anyPlaceLabel = stringResource(R.string.noshow_place_any)
    val selectedPlaceLabel = waypointId
    ?.let { id -> namedWaypoints.firstOrNull { it.id == id }?.name }
    ?: anyPlaceLabel
    // Material 3 DatePickerState.selectedDateMillis is UTC midnight (00:00:00Z).
    // Extract the calendar date in UTC before applying the local time in the device zone;
    // reading it in ZoneId.systemDefault() shifted the date back one day west of UTC.
    val dateLabel = dateMillis?.let { formatNoShowDate(it) }
        ?: stringResource(R.string.noshow_pick_date)
    val timeLabel = if (hour != null && minute != null) {
        String.format(Locale.ROOT, "%02d:%02d", hour, minute)
    } else {
        stringResource(R.string.noshow_pick_time)
    }
    val expectedAt: Instant? = remember(dateMillis, hour, minute) {
        assembleNoShowExpectedAt(dateMillis, hour, minute)
    }
    val graceOptions = remember { listOf(0, 15, 30, 60, 120) }
    val scheduledMessage = stringResource(R.string.noshow_scheduled)
    val resources = LocalResources.current
    fun graceLabel(minutesValue: Int): String =
    resources.getQuantityString(R.plurals.noshow_grace_minutes, minutesValue, minutesValue)

    Card {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.noshow_title, user.name),
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // Expected place: "Anywhere" plus one entry per named saved place,
            // mirroring the arrival-trigger dropdown in AutoToggleRow.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.noshow_place_label),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.weight(1.3f)) {
                    OutlinedTextField(
                        selectedPlaceLabel, {},
                        interactionSource = interactionSourceClickable { placeExpanded = true },
                        readOnly = true,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = placeExpanded)
                        },
                    )
                    DropdownMenu(placeExpanded, { placeExpanded = false }) {
                        SelectableDropdownMenuItem(
                            selected = waypointId == null,
                            onClick = {
                                placeExpanded = false
                                waypointId = null
                            },
                            text = { Text(anyPlaceLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            selectedLeadingIcon = { IconCheck() },
                        )
                        namedWaypoints.forEach { waypoint ->
                            SelectableDropdownMenuItem(
                                selected = waypointId == waypoint.id,
                                onClick = {
                                    placeExpanded = false
                                    waypointId = waypoint.id
                                },
                                text = { Text(waypoint.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                selectedLeadingIcon = { IconCheck() },
                            )
                        }
                    }
                }
            }

            // Expected date + time rows, opening the shared pickers.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    { showDatePicker = true },
                    Modifier.weight(1f),
                ) {
                    Text(dateLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    { showTimePicker = true },
                    Modifier.weight(1f),
                ) {
                    Text(timeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            // Grace period dropdown.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.noshow_grace_label),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.weight(1.3f)) {
                    OutlinedTextField(
                        graceLabel(graceMinutes), {},
                        interactionSource = interactionSourceClickable { graceExpanded = true },
                        readOnly = true,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = graceExpanded)
                        },
                    )
                    DropdownMenu(graceExpanded, { graceExpanded = false }) {
                        graceOptions.forEach { option ->
                            SelectableDropdownMenuItem(
                                selected = graceMinutes == option,
                                onClick = {
                                    graceExpanded = false
                                    graceMinutes = option
                                },
                                text = { Text(graceLabel(option), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                selectedLeadingIcon = { IconCheck() },
                            )
                        }
                    }
                }
            }

            Button(
                {
                    val at = expectedAt ?: return@Button
                    actions.setNoShowAlert(user, waypointId, at, graceMinutes)
                    messenger.show(scheduledMessage)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = expectedAt != null,
            ) {
                Text(stringResource(R.string.noshow_save), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    if (showDatePicker) {
    val pickerState = rememberDatePickerState(dateMillis)
    DatePickerDialog(
        onDismissRequest = { showDatePicker = false },
        confirmButton = {
            Button(
                onClick = {
                    dateMillis = pickerState.selectedDateMillis
                    showDatePicker = false
                },
                enabled = pickerState.selectedDateMillis != null,
            ) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            Button(onClick = { showDatePicker = false }) {
                Text(stringResource(R.string.cancel))
            }
        },
    ) {
        DatePicker(pickerState)
    }
    }

    if (showTimePicker) {
    val pickerState = rememberTimePickerState(
        initialHour = hour ?: 12,
        initialMinute = minute ?: 0,
    )
    AlertDialog(
        onDismissRequest = { showTimePicker = false },
        confirmButton = {
            Button(
                onClick = {
                    hour = pickerState.hour
                    minute = pickerState.minute
                    showTimePicker = false
                },
            ) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            Button(onClick = { showTimePicker = false }) {
                Text(stringResource(R.string.cancel))
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        text = { TimePicker(pickerState) },
    )
    }
}

/** Formats a Material 3 DatePicker UTC-midnight [dateMillis] as its ISO calendar date. */
internal fun formatNoShowDate(dateMillis: Long): String =
    JavaInstant.ofEpochMilli(dateMillis).atZone(ZoneOffset.UTC).toLocalDate().toString()

/**
 * Combines a Material 3 DatePicker UTC-midnight [dateMillis] with local [hour]/[minute] in [zone].
 * Returns null if any component is missing.
 */
internal fun assembleNoShowExpectedAt(
    dateMillis: Long?,
    hour: Int?,
    minute: Int?,
    zone: ZoneId = ZoneId.systemDefault(),
): Instant? {
    if (dateMillis == null || hour == null || minute == null) return null
    val date = JavaInstant.ofEpochMilli(dateMillis).atZone(ZoneOffset.UTC).toLocalDate()
    val zoned = LocalDate.of(date.year, date.month, date.dayOfMonth)
        .atTime(LocalTime.of(hour, minute))
        .atZone(zone)
    return Instant.fromEpochMilliseconds(zoned.toInstant().toEpochMilli())
}
