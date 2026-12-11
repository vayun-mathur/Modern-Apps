package com.vayunmathur.parentalcontrols.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.data.BedtimeSchedule
import com.vayunmathur.parentalcontrols.platform.SupervisionUiState
import com.vayunmathur.library.ui.R as UiR

/** Actions the bedtime screen can take. */
data class BedtimeActions(
    val onEnabledChange: (Boolean) -> Unit,
    val onStartChange: (Int, Int) -> Unit,
    val onEndChange: (Int, Int) -> Unit,
    val onToggleDay: (Int) -> Unit,
    val onAppBedtimeChange: (String, Boolean) -> Unit,
)

/** The nightly window, the days it applies to, and which apps it covers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BedtimeScreen(
    state: SupervisionUiState,
    actions: BedtimeActions,
) {
    var picking by rememberSaveable { mutableStateOf<Picking?>(null) }
    val schedule = state.schedule

    AppScaffold(
        title = stringResource(R.string.bedtime_title),
    ) { pad ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(pad)) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    SettingsSection {
                        SettingsSwitchRow(
                            title = stringResource(R.string.bedtime_enable),
                            supportingText = stringResource(R.string.bedtime_enable_hint),
                            checked = schedule.enabled,
                            onCheckedChange = actions.onEnabledChange,
                        )
                        SettingsRow(
                            title = stringResource(R.string.schedule_start),
                            supportingText = formatMinute(schedule.startMinute),
                            enabled = schedule.enabled,
                            onClick = { picking = Picking.Start },
                        )
                        SettingsRow(
                            title = stringResource(R.string.schedule_end),
                            supportingText = formatMinute(schedule.endMinute),
                            enabled = schedule.enabled,
                            onClick = { picking = Picking.End },
                        )
                    }
                }

                item {
                    SettingsSection(title = stringResource(R.string.schedule_days)) {
                        BedtimeDayChips(
                            schedule = schedule,
                            onToggleDay = actions.onToggleDay,
                        )
                    }
                }

                item {
                    SettingsSection(title = stringResource(R.string.bedtime_apps)) {
                        if (state.apps.isEmpty()) {
                            SettingsRow(
                                title =
                                    stringResource(
                                        if (state.loading) R.string.apps_loading else R.string.apps_empty,
                                    ),
                            )
                        }
                    }
                }

                items(state.apps.size, key = { state.apps[it].packageName }) { index ->
                    val app = state.apps[index]
                    SettingsSwitchRow(
                        title = app.label,
                        checked = app.rule?.blockedAtBedtime == true,
                        enabled = schedule.enabled,
                        onCheckedChange = { actions.onAppBedtimeChange(app.packageName, it) },
                    )
                }
            }
        }
    }

    val active = picking
    if (active != null) {
        BedtimeTimePickerDialog(
            active = active,
            schedule = schedule,
            onDismiss = { picking = null },
            onSave = { hour, minute ->
                if (active == Picking.Start) {
                    actions.onStartChange(hour, minute)
                } else {
                    actions.onEndChange(hour, minute)
                }
                picking = null
            },
        )
    }
}

@Composable
private fun BedtimeDayChips(
    schedule: BedtimeSchedule,
    onToggleDay: (Int) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val labels = stringResource(R.string.bedtime_day_initials).split(",")
        val fullNames = stringResource(R.string.bedtime_day_names).split(",")
        for (day in 0 until BedtimeSchedule.DAYS_IN_WEEK) {
            val shortLabel = labels.getOrElse(day) { "?" }
            val spokenName = fullNames.getOrElse(day) { shortLabel }
            FilterChip(
                selected = schedule.isDaySet(day),
                onClick = { onToggleDay(day) },
                enabled = schedule.enabled,
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics {
                            contentDescription = spokenName
                            role = Role.Checkbox
                        },
                label = { Text(shortLabel, maxLines = 1) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BedtimeTimePickerDialog(
    active: Picking,
    schedule: BedtimeSchedule,
    onDismiss: () -> Unit,
    onSave: (Int, Int) -> Unit,
) {
    key(active) {
        val initial = if (active == Picking.Start) schedule.startMinute else schedule.endMinute
        val timeState =
            rememberTimePickerState(
                initialHour = initial / 60,
                initialMinute = initial % 60,
            )
        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(
                    stringResource(
                        if (active == Picking.Start) R.string.schedule_start else R.string.schedule_end,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    TimePicker(state = timeState)
                }
            },
            confirmButton = {
                TextButton(onClick = { onSave(timeState.hour, timeState.minute) }) {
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
}

private enum class Picking { Start, End }

private fun formatMinute(minuteOfDay: Int): String = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)
