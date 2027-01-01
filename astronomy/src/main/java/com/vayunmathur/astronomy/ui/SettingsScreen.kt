package com.vayunmathur.astronomy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.domain.projection.ViewState
import com.vayunmathur.astronomy.platform.ConstellationMode
import com.vayunmathur.astronomy.platform.SettingsActions
import com.vayunmathur.astronomy.platform.SettingsUiState
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.ui.SettingsPage as SharedSettingsPage

private const val MIN_LAT_DEG = -90.0
private const val MAX_LAT_DEG = 90.0
private const val MIN_LON_DEG = -180.0
private const val MAX_LON_DEG = 180.0

/**
 * The settings screen, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@Composable
fun SettingsScreen(
    backStack: NavBackStack<Route>,
    state: SettingsUiState,
    actions: SettingsActions,
) {
    var latText by rememberSaveable(state.latDeg) { mutableStateOf(state.latDeg?.toString() ?: "") }
    var lonText by rememberSaveable(state.lonDeg) { mutableStateOf(state.lonDeg?.toString() ?: "") }

    val parsedLat = latText.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in MIN_LAT_DEG..MAX_LAT_DEG }
    val parsedLon = lonText.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in MIN_LON_DEG..MAX_LON_DEG }
    val latError = latText.isNotBlank() && parsedLat == null
    val lonError = lonText.isNotBlank() && parsedLon == null
    val canSave = parsedLat != null && parsedLon != null

    val offLabel = stringResource(R.string.off)
    val linesLabel = stringResource(R.string.lines_only)
    val linesArtLabel = stringResource(R.string.lines_art)
    val locationSavedMsg = stringResource(R.string.location_saved)
    val messenger = rememberMessenger()
    // Captured for the slider value formatters below, which are plain
    // lambdas and cannot call stringResource themselves.
    val resources = LocalResources.current

    SharedSettingsPage(
        title = stringResource(R.string.settings),
        onNavigateBack = { backStack.pop() },
    ) {
        Section(title = stringResource(R.string.display)) {
            Choice(
                title = stringResource(R.string.constellations),
                selected = state.constellationMode,
                options =
                    listOf(
                        ConstellationMode.OFF,
                        ConstellationMode.LINES,
                        ConstellationMode.LINES_AND_ART,
                    ),
                label = {
                    when (it) {
                        ConstellationMode.OFF -> offLabel
                        ConstellationMode.LINES -> linesLabel
                        ConstellationMode.LINES_AND_ART -> linesArtLabel
                    }
                },
                onSelect = { actions.setShowConstellations(it) },
            )
            Toggle(
                title = stringResource(R.string.coordinate_grid_whole_sphere),
                checked = state.showGrid,
                onCheckedChange = { actions.setShowGrid(it) },
            )
            Toggle(
                title = stringResource(R.string.show_deep_sky),
                checked = state.showDeepSky,
                onCheckedChange = { actions.setShowDeepSky(it) },
            )
            Toggle(
                title = stringResource(R.string.planets_sun_moon),
                checked = state.showPlanets,
                onCheckedChange = { actions.setShowPlanets(it) },
            )
            Toggle(
                title = stringResource(R.string.show_satellites),
                checked = state.showSatellites,
                onCheckedChange = { actions.setShowSatellites(it) },
            )
            // No below-horizon switch here: the sky deliberately always renders
            // the full sphere (see ViewModel / projection comments).
            Toggle(
                title = stringResource(R.string.night_mode),
                checked = state.nightMode,
                onCheckedChange = { actions.setNightMode(it) },
            )
            Slider(
                title = stringResource(R.string.magnitude_limit, state.magLimit.format(1)),
                value = state.magLimit,
                onValueChange = { actions.setMagLimit(it) },
                valueRange = 1f..7f,
                valueFormatter = { resources.getString(R.string.magnitude_limit, it.format(1)) },
            )
            Slider(
                title = stringResource(R.string.fov, state.fovDeg.toInt().toString()),
                value = state.fovDeg,
                onValueChange = { actions.setFov(it) },
                valueRange = ViewState.MIN_FOV_DEG..ViewState.MAX_FOV_DEG,
                valueFormatter = { resources.getString(R.string.fov, it.toInt().toString()) },
            )
        }

        Divider()

        Section(title = stringResource(R.string.location)) {
            TextInput(
                title = stringResource(R.string.latitude_deg),
                description = if (latError) stringResource(R.string.invalid_latitude) else null,
                value = latText,
                onValueChange = { latText = it },
                keyboardType = KeyboardType.DecimalSigned,
                isError = latError,
            )
            TextInput(
                title = stringResource(R.string.longitude_deg),
                description = if (lonError) stringResource(R.string.invalid_longitude) else null,
                value = lonText,
                onValueChange = { lonText = it },
                keyboardType = KeyboardType.DecimalSigned,
                isError = lonError,
            )
            Action(
                title = stringResource(R.string.save_location),
                enabled = canSave,
                onClick = {
                    if (parsedLat != null && parsedLon != null) {
                        actions.setManualLocation(parsedLat, parsedLon)
                        messenger.show(locationSavedMsg)
                    }
                },
            )
            Action(
                title = stringResource(R.string.use_current_location),
                onClick = { actions.refreshLocation() },
            )
        }
    }
}

private fun Float.format(d: Int): String = "%.${d}f".format(this)
