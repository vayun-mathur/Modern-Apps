package com.vayunmathur.flashcards.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.ui.SettingsActions
import com.vayunmathur.flashcards.platform.setDesiredRetentionImpl
import com.vayunmathur.flashcards.platform.setNewPerDayImpl
import com.vayunmathur.flashcards.platform.setMaxReviewsImpl
import com.vayunmathur.flashcards.platform.setThemeModeImpl
import com.vayunmathur.flashcards.platform.setAutoPlayImpl
import com.vayunmathur.flashcards.platform.setReminderEnabledImpl
import com.vayunmathur.flashcards.platform.setReminderTimeImpl
import com.vayunmathur.flashcards.platform.saveDeckPresetImpl
import com.vayunmathur.flashcards.platform.applyDeckPresetImpl
import com.vayunmathur.flashcards.platform.deleteDeckPresetImpl
import com.vayunmathur.flashcards.platform.optimizeAllDecksImpl
import com.vayunmathur.flashcards.platform.exportApkgImpl
import com.vayunmathur.flashcards.ui.SettingsUiState
import com.vayunmathur.flashcards.ui.ThemeMode
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack
import kotlin.math.roundToInt

/** The settings screen. ViewModel-free so previews can render it. */
@Composable
fun SettingsScreen(state: SettingsUiState, actions: SettingsActions) {
    AppScaffold(
        title = stringResource(R.string.nav_settings),
        onNavigateBack = { actions.back() },
    ) { paddingValues ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState()),
        ) {
            SettingsSection(title = stringResource(R.string.study)) {
                SliderRow(
                    title = stringResource(R.string.setting_retention),
                    value = "${(state.desiredRetention * 100).roundToInt()}%",
                    sliderValue = state.desiredRetention.toFloat(),
                    range = 0.70f..0.98f,
                    steps = 13,
                    onChange = { actions.setDesiredRetention(it.toDouble()) },
                )
                SliderRow(
                    title = stringResource(R.string.setting_new_per_day),
                    value = state.newPerDay.toString(),
                    sliderValue = state.newPerDay.toFloat(),
                    range = 0f..50f,
                    steps = 49,
                    onChange = { actions.setNewPerDay(it.roundToInt()) },
                )
                SliderRow(
                    title = stringResource(R.string.setting_max_reviews),
                    value = state.maxReviews.toString(),
                    sliderValue = state.maxReviews.toFloat(),
                    range = 0f..500f,
                    steps = 0,
                    onChange = { actions.setMaxReviews((it / 10).roundToInt() * 10) },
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
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(preset.name)
                            Text(
                                "${preset.newPerDay} · ${preset.maxReviews} · ${(preset.desiredRetention * 100).roundToInt()}%",
                                style = MaterialTheme.typography.bodySmall,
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

/** Minimum review count before FSRS optimization is meaningful. Mirrors the VM guard. */
private const val FSRS_MIN_REVIEWS = 200

@Composable
private fun SliderRow(
    title: String,
    value: String,
    sliderValue: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title)
            Text(value)
        }
        Slider(
            value = sliderValue.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
        )
    }
}

@Composable
private fun ThemeChip(labelRes: Int, mode: Int, selected: Int, actions: SettingsActions) {
    FilterChip(
        selected = selected == mode,
        onClick = { actions.setThemeMode(mode) },
        label = { Text(stringResource(labelRes)) },
    )
}
