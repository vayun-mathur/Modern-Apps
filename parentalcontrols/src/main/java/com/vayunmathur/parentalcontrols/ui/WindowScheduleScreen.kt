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
import com.vayunmathur.parentalcontrols.domain.TimeWindow
import com.vayunmathur.parentalcontrols.platform.SupervisableApp
import com.vayunmathur.library.ui.R as UiR

/** Actions any supervised window screen can take. */
data class WindowScheduleActions(
    val onEnabledChange: (Boolean) -> Unit,
    val onStartChange: (Int, Int) -> Unit,
    val onEndChange: (Int, Int) -> Unit,
    val onToggleDay: (Int) -> Unit,
    val onAppAllowChange: (String, Boolean) -> Unit,
)

/**
 * A supervised window editor shared by downtime and school time.
 *
 * Same shape as the bedtime screen with different labels: master switch, start/end pickers,
 * day chips, and the per-app allow-list (apps that stay usable inside the window). Bedtime
 * keeps its own screen because it predates this one and uses block-list semantics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WindowScheduleScreen(
    title: String,
    enableLabel: String,
    enableHint: String,
    startLabel: String,
    endLabel: String,
    daysLabel: String,
    appsLabel: String,
    dayInitials: String,
    enabled: Boolean,
    startMinute: Int,
    endMinute: Int,
    daysMask: Int,
    apps: List<SupervisableApp>,
    loading: Boolean,
    actions: WindowScheduleActions,
) {
    var picking by rememberSaveable { mutableStateOf<WindowPicking?>(null) }

    AppScaffold(
        title = title,
    ) { pad ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(pad)) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    SettingsSection {
                        SettingsSwitchRow(
                            title = enableLabel,
                            supportingText = enableHint,
                            checked = enabled,
                            onCheckedChange = actions.onEnabledChange,
                        )
                        SettingsRow(
                            title = startLabel,
                            supportingText = formatWindowMinute(startMinute),
                            enabled = enabled,
                            onClick = { picking = WindowPicking.Start },
                        )
                        SettingsRow(
                            title = endLabel,
                            supportingText = formatWindowMinute(endMinute),
                            enabled = enabled,
                            onClick = { picking = WindowPicking.End },
                        )
                    }
                }

                item {
                    SettingsSection(title = daysLabel) {
                        WindowDayChips(
                            dayInitials = dayInitials,
                            daysMask = daysMask,
                            enabled = enabled,
                            onToggleDay = actions.onToggleDay,
                        )
                    }
                }

                item {
                    SettingsSection(title = appsLabel) {
                        if (apps.isEmpty()) {
                            SettingsRow(
                                title =
                                    stringResource(
                                        if (loading) R.string.apps_loading else R.string.apps_empty,
                                    ),
                            )
                        }
                    }
                }

                items(apps.size, key = { apps[it].packageName }) { index ->
                    val app = apps[index]
                    SettingsSwitchRow(
                        title = app.label,
                        checked = app.rule?.allowedInDowntime == true,
                        enabled = enabled,
                        onCheckedChange = { actions.onAppAllowChange(app.packageName, it) },
                    )
                }
            }
        }
    }

    val active = picking
    if (active != null) {
        WindowTimePickerDialog(
            active = active,
            startLabel = startLabel,
            endLabel = endLabel,
            startMinute = startMinute,
            endMinute = endMinute,
            onDismiss = { picking = null },
            onSave = { hour, minute ->
                if (active == WindowPicking.Start) {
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
private fun WindowDayChips(
    dayInitials: String,
    daysMask: Int,
    enabled: Boolean,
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
        val labels = dayInitials.split(",")
        val fullNames = stringResource(R.string.bedtime_day_names).split(",")
        for (day in 0 until TimeWindow.DAYS_IN_WEEK) {
            val shortLabel = labels.getOrElse(day) { "?" }
            val spokenName = fullNames.getOrElse(day) { shortLabel }
            val set = (daysMask shr day) and 1 == 1
            FilterChip(
                selected = set,
                onClick = { onToggleDay(day) },
                enabled = enabled,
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
private fun WindowTimePickerDialog(
    active: WindowPicking,
    startLabel: String,
    endLabel: String,
    startMinute: Int,
    endMinute: Int,
    onDismiss: () -> Unit,
    onSave: (Int, Int) -> Unit,
) {
    key(active) {
        val initial = if (active == WindowPicking.Start) startMinute else endMinute
        val timeState =
            rememberTimePickerState(
                initialHour = initial / 60,
                initialMinute = initial % 60,
            )
        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(
                    if (active == WindowPicking.Start) startLabel else endLabel,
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

private enum class WindowPicking { Start, End }

private fun formatWindowMinute(minuteOfDay: Int): String = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)
