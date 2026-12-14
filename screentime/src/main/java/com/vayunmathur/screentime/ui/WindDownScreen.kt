package com.vayunmathur.screentime.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TimePicker
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.ScreenTimeUiState
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WindDownScreen(
    state: ScreenTimeUiState,
    onEnabledChange: (Boolean) -> Unit,
    onStartChange: (Int, Int) -> Unit,
    onEndChange: (Int, Int) -> Unit,
    onToggleDay: (Int) -> Unit,
    onGrayscaleChange: (Boolean) -> Unit,
    onDndChange: (Boolean) -> Unit,
    onManualWindDown: (Int?) -> Unit = {},
) {
    var picking by rememberSaveable { mutableStateOf<WindDownPicking?>(null) }
    val schedule = state.windDown

    AppScaffold(
        title = stringResource(R.string.winddown_title),
    ) { pad ->
        DesktopMaxWidthContainer {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = pad,
            ) {
                item {
                    SettingsSection {
                        SettingsSwitchRow(
                            title = stringResource(R.string.winddown_enable),
                            supportingText = stringResource(R.string.winddown_enable_hint),
                            checked = schedule.enabled,
                            onCheckedChange = onEnabledChange,
                        )
                        SettingsRow(
                            title = stringResource(R.string.winddown_start),
                            supportingText = formatWindDownMinute(schedule.startMinute),
                            enabled = schedule.enabled,
                            onClick = { picking = WindDownPicking.Start },
                        )
                        SettingsRow(
                            title = stringResource(R.string.winddown_end),
                            supportingText = formatWindDownMinute(schedule.endMinute),
                            enabled = schedule.enabled,
                            onClick = { picking = WindDownPicking.End },
                        )
                        FlowRow(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val labels = stringResource(R.string.day_initials).split(",")
                            val locale = Locale.getDefault()
                            for (day in 0 until WINDDOWN_DAYS) {
                                val fullDayName =
                                    DayOfWeek.of(day + 1).getDisplayName(TextStyle.FULL, locale)
                                FilterChip(
                                    selected = (schedule.daysMask shr day) and 1 == 1,
                                    onClick = { onToggleDay(day) },
                                    enabled = schedule.enabled,
                                    modifier =
                                        Modifier.semantics {
                                            contentDescription = fullDayName
                                        },
                                    label = { Text(labels.getOrElse(day) { "?" }, maxLines = 1) },
                                )
                            }
                        }
                    }
                }

                item {
                    SettingsSection(title = stringResource(R.string.winddown_effects)) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.winddown_grayscale),
                            supportingText =
                                if (state.grayscaleSupported) {
                                    stringResource(R.string.winddown_grayscale_hint)
                                } else {
                                    stringResource(R.string.winddown_grayscale_unavailable)
                                },
                            checked = schedule.grayscale,
                            enabled = schedule.enabled && state.grayscaleSupported,
                            onCheckedChange = onGrayscaleChange,
                        )
                        SettingsSwitchRow(
                            title = stringResource(R.string.winddown_dnd),
                            supportingText = stringResource(R.string.winddown_dnd_hint),
                            checked = schedule.doNotDisturb,
                            enabled = schedule.enabled,
                            onCheckedChange = onDndChange,
                        )
                    }
                }

                item {
                    SettingsSection(title = stringResource(R.string.winddown_custom)) {
                        val manualEnd = state.manualWindDownEndEpochMs
                        if (manualEnd != null && manualEnd > System.currentTimeMillis()) {
                            SettingsRow(
                                title =
                                    stringResource(
                                        R.string.winddown_active_until,
                                        formatWindDownMinute(
                                            java.time.Instant
                                                .ofEpochMilli(manualEnd)
                                                .atZone(java.time.ZoneId.systemDefault())
                                                .toLocalTime()
                                                .let { it.hour * MINUTES_PER_HOUR + it.minute },
                                        ),
                                    ),
                            )
                            SettingsRow(
                                title = stringResource(R.string.winddown_end_now),
                                onClick = { onManualWindDown(null) },
                            )
                        } else {
                            for (minutes in MANUAL_WINDDOWN_MINUTES) {
                                SettingsRow(
                                    title =
                                        stringResource(
                                            R.string.winddown_for_duration,
                                            formatMinutes(minutes.toLong()),
                                        ),
                                    onClick = { onManualWindDown(minutes) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val active = picking
    if (active != null) {
        key(active) {
            // The schedule is Room-persisted; a corrupt or legacy row can hold a minute
            // outside 0..1439, and TimePickerState throws on an out-of-range hour/minute.
            val initial =
                (if (active == WindDownPicking.Start) schedule.startMinute else schedule.endMinute)
                    .coerceIn(0, MINUTES_PER_DAY - 1)
            val timeState =
                rememberTimePickerState(
                    initialHour = initial / 60,
                    initialMinute = initial % 60,
                )
            AlertDialog(
                onDismissRequest = { picking = null },
                title = {
                    Text(
                        stringResource(
                            if (active == WindDownPicking.Start) R.string.winddown_start else R.string.winddown_end,
                        ),
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        TimePicker(state = timeState)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (active == WindDownPicking.Start) {
                            onStartChange(timeState.hour, timeState.minute)
                        } else {
                            onEndChange(timeState.hour, timeState.minute)
                        }
                        picking = null
                    }) { Text(stringResource(R.string.save)) }
                },
                dismissButton = {
                    TextButton(onClick = { picking = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
    }
}

private enum class WindDownPicking { Start, End }

private const val WINDDOWN_DAYS = 7
private const val MINUTES_PER_DAY = 24 * 60
private const val MINUTES_PER_HOUR = 60

/** Durations offered for a manual ("custom") wind-down, in minutes. */
private val MANUAL_WINDDOWN_MINUTES = listOf(30, 60, 120)

private fun formatWindDownMinute(minuteOfDay: Int): String {
    val clamped = minuteOfDay.coerceIn(0, MINUTES_PER_DAY - 1)
    return "%02d:%02d".format(clamped / 60, clamped % 60)
}
