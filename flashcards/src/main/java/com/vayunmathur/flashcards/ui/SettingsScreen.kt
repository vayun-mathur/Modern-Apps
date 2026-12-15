package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSliderRow
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import kotlin.math.roundToInt

/** The settings screen. ViewModel-free so previews can render it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions,
    /** Seeds vertical scroll offset so screenshot previews can capture lower sections. */
    initialScrollPx: Int = 0,
) {
    AppScaffold(
        title = stringResource(R.string.nav_settings),
        onNavigateBack = { actions.back() },
    ) { paddingValues ->
        DesktopMaxWidthContainer(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState(initial = initialScrollPx)),
            ) {
            SettingsSection(title = stringResource(R.string.study)) {
                SettingsSliderRow(
                    title = stringResource(R.string.setting_retention),
                    valueLabel = "${(state.desiredRetention * 100).roundToInt()}%",
                    value = state.desiredRetention.toFloat().coerceIn(0.70f, 0.98f),
                    valueRange = 0.70f..0.98f,
                    steps = 13,
                    valueFormatter = { "${(it * 100).roundToInt()}%" },
                    onValueChange = { actions.setDesiredRetention(it.toDouble()) },
                )
                SettingsSliderRow(
                    title = stringResource(R.string.setting_new_per_day),
                    valueLabel = state.newPerDay.toString(),
                    value = state.newPerDay.toFloat().coerceIn(0f, 50f),
                    valueRange = 0f..50f,
                    steps = 49,
                    valueFormatter = { it.roundToInt().toString() },
                    onValueChange = { actions.setNewPerDay(it.roundToInt()) },
                )
                SettingsSliderRow(
                    title = stringResource(R.string.setting_max_reviews),
                    valueLabel = state.maxReviews.toString(),
                    value = state.maxReviews.toFloat().coerceIn(0f, 500f),
                    valueRange = 0f..500f,
                    steps = 0,
                    valueFormatter = { ((it / 10).roundToInt() * 10).toString() },
                    onValueChange = { actions.setMaxReviews((it / 10).roundToInt() * 10) },
                )
                SettingsSwitchRow(
                    title = stringResource(R.string.setting_auto_play),
                    supportingText = stringResource(R.string.setting_auto_play_hint),
                    checked = state.autoPlay,
                    onCheckedChange = { actions.setAutoPlay(it) },
                )
            }

            SettingsSection(title = stringResource(R.string.settings_reminders)) {
                SettingsSwitchRow(
                    title = stringResource(R.string.setting_reminder_enabled),
                    checked = state.reminderEnabled,
                    onCheckedChange = { actions.setReminderEnabled(it) },
                )
                SettingsRow(
                    title = stringResource(R.string.setting_reminder_time),
                    supportingText = "%02d:%02d".format(state.reminderHour, state.reminderMinute),
                    enabled = state.reminderEnabled,
                    onClick = { actions.openReminderTimeDialog() },
                )
            }

            SettingsSection(title = stringResource(R.string.settings_appearance)) {
                FlowRow(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ThemeChip(R.string.theme_system, ThemeMode.SYSTEM, state.themeMode, actions)
                    ThemeChip(R.string.theme_light, ThemeMode.LIGHT, state.themeMode, actions)
                    ThemeChip(R.string.theme_dark, ThemeMode.DARK, state.themeMode, actions)
                }
            }

            SettingsSection(title = stringResource(R.string.settings_data)) {
                SettingsRow(
                    title = stringResource(R.string.manage_note_types),
                    onClick = { actions.manageNoteTypes() },
                )
                SettingsRow(
                    title = stringResource(R.string.export_collection),
                    supportingText = stringResource(R.string.export_collection_hint),
                    onClick = { actions.exportCollection() },
                )
                SettingsRow(
                    title = stringResource(R.string.optimize_fsrs),
                    supportingText = pluralStringResource(R.plurals.optimize_fsrs_hint, FSRS_MIN_REVIEWS, FSRS_MIN_REVIEWS),
                    onClick = { actions.optimizeFsrs() },
                )
            }

            SettingsSection(title = stringResource(R.string.settings_presets)) {
                SettingsRow(
                    title = stringResource(R.string.save_preset),
                    onClick = { actions.openPresetNameDialog() },
                )
                state.presets.forEach { preset ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                preset.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${preset.newPerDay} · ${preset.maxReviews} · ${(preset.desiredRetention * 100).roundToInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { actions.applyDeckPreset(preset.name) }) {
                            Text(stringResource(R.string.apply_preset))
                        }
                        IconButton(onClick = { actions.deleteDeckPreset(preset.name) }) { IconDelete() }
                    }
                }
            }
            }
        }
    }
}

/** Minimum review count before FSRS optimization is meaningful. Mirrors the VM guard. */
private const val FSRS_MIN_REVIEWS = 200

@Composable
private fun ThemeChip(labelRes: Int, mode: Int, selected: Int, actions: SettingsActions) {
    FilterChip(
        selected = selected == mode,
        onClick = { actions.setThemeMode(mode) },
        label = { Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}
