package com.vayunmathur.games.arrows.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.arrows.R
import com.vayunmathur.games.arrows.platform.SettingsActions
import com.vayunmathur.games.arrows.platform.SettingsUiState
import com.vayunmathur.library.ui.DailyReminderSettingsSection
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.SettingsPage as LibrarySettingsPage

/** The settings screen, ViewModel-free so a preview can render it. */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions,
    onBack: () -> Unit,
) {
    LibrarySettingsPage(
        title = stringResource(UiR.string.settings),
        onNavigateBack = onBack,
    ) {
        Section {
            Toggle(
                title = stringResource(R.string.show_routes),
                description = stringResource(R.string.show_routes_description),
                checked = state.showRoutes,
                onCheckedChange = actions::setShowRoutes,
            )
        }
        DailyReminderSettingsSection(
            enabled = state.reminderEnabled,
            hour = state.reminderHour,
            minute = state.reminderMinute,
            onEnabledChange = actions::setReminderEnabled,
            onTimeChange = actions::setReminderTime,
        )
    }
}
