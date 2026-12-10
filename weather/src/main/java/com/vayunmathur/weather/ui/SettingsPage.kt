package com.vayunmathur.weather.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.SettingsPage as LibrarySettingsPage
import com.vayunmathur.library.ui.settingsBinding
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.weather.R
import com.vayunmathur.weather.Route
import com.vayunmathur.weather.domain.formatUnitsSummary
import com.vayunmathur.weather.platform.DisplayUnits
import com.vayunmathur.weather.platform.WeatherViewModel
import com.vayunmathur.weather.platform.rememberDisplayUnits

/**
 * Weather settings, built only from the library settings system: the
 * page host plus its DSL controls, no raw rows or fields. Persistence
 * goes through [com.vayunmathur.weather.data.WeatherPrefs] (the `ds`
 * below and the toggle binding); this file opens no DataStore.
 */
@Composable
fun SettingsPage(backStack: NavBackStack<Route>, viewModel: WeatherViewModel) {
    val backgroundRefresh by viewModel.backgroundRefresh.collectAsState()
    val prefs = viewModel.prefs
    SettingsContent(
        backgroundRefresh = backgroundRefresh,
        units = rememberDisplayUnits(),
        ds = prefs,
        onBackgroundRefreshChange = viewModel::setBackgroundRefresh,
        onBack = { backStack.pop() },
    )
}

/**
 * Stateless settings body behind [SettingsPage]: every value is a
 * parameter, so Compose previews (src/screenshotTest) render the real
 * screen from literal fixtures with no ViewModel or DataStore.
 */
@Composable
internal fun SettingsContent(
    backgroundRefresh: Boolean,
    units: DisplayUnits,
    ds: com.vayunmathur.weather.data.WeatherPrefs? = null,
    onBackgroundRefreshChange: (Boolean) -> Unit = {},
    onOpenUnits: (() -> Unit)? = null,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    LibrarySettingsPage(
        title = stringResource(com.vayunmathur.library.ui.R.string.settings),
        onNavigateBack = onBack,
        importExport = true,
        ds = ds,
    ) {
        Section(stringResource(R.string.settings_refresh)) {
            Toggle(
                title = stringResource(R.string.settings_background_refresh),
                description = stringResource(R.string.settings_background_refresh_description),
                binding = settingsBinding(backgroundRefresh, onBackgroundRefreshChange),
            )
        }
        Section(stringResource(R.string.settings_display)) {
            Info(
                title = stringResource(R.string.settings_current_units),
                value = formatUnitsSummary(units.temperature, units.wind, units.pressure),
            )
            Action(
                title = stringResource(R.string.set_units),
                description = stringResource(R.string.settings_units_description),
                onClick = onOpenUnits ?: { openRegionalUnitsSettings(context) },
            )
        }
    }
}
