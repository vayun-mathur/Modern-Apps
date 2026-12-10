package com.vayunmathur.games.wordmaker.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.games.wordmaker.data.WheelSpacing
import com.vayunmathur.games.wordmaker.platform.SettingsActions
import com.vayunmathur.games.wordmaker.platform.SettingsUiState
import com.vayunmathur.library.ui.DailyReminderSettingsSection
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.SettingsPage as SharedSettingsPage

/** The settings screen, ViewModel-free so a preview can render it. */
@Composable
fun SettingsScreen(state: SettingsUiState, actions: SettingsActions, onBack: () -> Unit) {
    SharedSettingsPage(
        title = stringResource(UiR.string.settings),
        onNavigateBack = onBack,
    ) {
        Section {
            Toggle(
                title = stringResource(R.string.tap_to_spell),
                description = stringResource(R.string.tap_to_spell_description),
                checked = state.tapToSpell,
                onCheckedChange = { actions.setTapToSpell(it) },
            )
            // Pre-resolved because Choice's `label` is a plain lambda, not a
            // composable one, so stringResource cannot be called inside it.
            val spacingLabels = mapOf(
                WheelSpacing.DEFAULT to stringResource(R.string.wheel_spacing_default),
                WheelSpacing.WIDE to stringResource(R.string.wheel_spacing_wide),
                WheelSpacing.WIDER to stringResource(R.string.wheel_spacing_wider),
                WheelSpacing.WIDEST to stringResource(R.string.wheel_spacing_widest),
            )
            Choice(
                title = stringResource(R.string.wheel_spacing),
                selected = state.wheelSpacing,
                options = WheelSpacing.entries,
                label = { spacingLabels.getValue(it) },
                onSelect = { actions.setWheelSpacing(it) },
            )
        }
        DailyReminderSettingsSection(
            enabled = state.reminderEnabled,
            hour = state.reminderHour,
            minute = state.reminderMinute,
            onEnabledChange = { actions.setReminderEnabled(it) },
            onTimeChange = { hour, minute -> actions.setReminderTime(hour, minute) },
        )
    }
}
