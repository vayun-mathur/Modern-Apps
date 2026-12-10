package com.vayunmathur.measure.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.SettingsPage as SharedSettingsPage
import com.vayunmathur.measure.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.measure.data.model.UnitSystem
import com.vayunmathur.measure.platform.SettingsActions
import com.vayunmathur.measure.platform.SettingsUiState

@Composable
fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    onBack: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenSaved: () -> Unit = {},
) {
    SharedSettingsPage(
        title = stringResource(UiR.string.settings),
        onNavigateBack = onBack,
    ) {
        Section(title = stringResource(R.string.settings_section_units)) {
            Toggle(
                title = stringResource(R.string.settings_imperial_units),
                description = stringResource(R.string.settings_imperial_units_summary),
                checked = state.unitSystem == UnitSystem.Imperial,
                onCheckedChange = {
                    actions.setUnitSystem(if (it) UnitSystem.Imperial else UnitSystem.Metric)
                },
            )
            Toggle(
                title = stringResource(R.string.settings_fractional_inches),
                description = stringResource(R.string.settings_fractional_inches_summary),
                checked = state.useFractionalInches,
                enabled = state.unitSystem == UnitSystem.Imperial,
                onCheckedChange = actions::setUseFractionalInches,
            )
        }
        Divider()
        Section(title = stringResource(R.string.tool_compass)) {
            Toggle(
                title = stringResource(R.string.settings_use_true_north),
                description = stringResource(R.string.settings_use_true_north_summary),
                checked = state.useTrueNorth,
                onCheckedChange = actions::setUseTrueNorth,
            )
        }
        Divider()
        Section(title = stringResource(R.string.settings_section_calibration)) {
            if (state.levelCalibrated) {
                DestructiveAction(
                    title = stringResource(R.string.level_clear_calibration),
                    description = stringResource(R.string.level_zeroed),
                    confirmLabel = stringResource(UiR.string.clear),
                    onConfirm = actions::clearLevelCalibration,
                )
            } else {
                Info(
                    title = stringResource(R.string.tool_level),
                    description = stringResource(R.string.settings_level_uncalibrated_summary),
                )
            }
        }
        Divider()
        Section(title = stringResource(R.string.settings_section_general)) {
            Toggle(
                title = stringResource(R.string.settings_haptic_feedback),
                checked = state.hapticsEnabled,
                onCheckedChange = actions::setHapticsEnabled,
            )
            Toggle(
                title = stringResource(R.string.settings_keep_screen_on),
                description = stringResource(R.string.settings_keep_screen_on_summary),
                checked = state.keepScreenOn,
                onCheckedChange = actions::setKeepScreenOn,
            )
            Action(
                title = stringResource(R.string.settings_saved_measurements),
                onClick = onOpenSaved,
            )
        }
        Divider()
        Section(title = stringResource(R.string.settings_section_advanced)) {
            Toggle(
                title = stringResource(R.string.settings_tracking_diagnostics),
                description = stringResource(R.string.settings_tracking_diagnostics_summary),
                checked = state.showDiagnostics,
                onCheckedChange = actions::setShowDiagnostics,
            )
            if (state.showDiagnostics) {
                Action(
                    title = stringResource(R.string.settings_open_diagnostics),
                    onClick = onOpenDiagnostics,
                )
            }
        }
    }
}
