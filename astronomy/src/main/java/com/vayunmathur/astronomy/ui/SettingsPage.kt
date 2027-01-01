package com.vayunmathur.astronomy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.platform.AstronomyViewModel
import com.vayunmathur.astronomy.platform.SettingsUiState
import com.vayunmathur.library.util.NavBackStack

/** Binds [AstronomyViewModel] to the stateless [SettingsScreen]. */
@Composable
fun SettingsPage(
    backStack: NavBackStack<Route>,
    viewModel: AstronomyViewModel,
) {
    val showConst by viewModel.constellationMode.collectAsState()
    val showGrid by viewModel.showGrid.collectAsState()
    val showDeep by viewModel.showDeepSky.collectAsState()
    val showPlanets by viewModel.showPlanets.collectAsState()
    val showSatellites by viewModel.showSatellites.collectAsState()
    val showBelow by viewModel.showBelowHorizon.collectAsState()
    val magLimit by viewModel.magLimit.collectAsState()
    val nightMode by viewModel.nightMode.collectAsState()
    val fov by viewModel.fovDeg.collectAsState()
    val observer by viewModel.observer.collectAsState()
    val catalog = viewModel.catalog

    SettingsScreen(
        backStack = backStack,
        state =
            SettingsUiState(
                constellationMode = showConst,
                showGrid = showGrid,
                showDeepSky = showDeep,
                showPlanets = showPlanets,
                showSatellites = showSatellites,
                showBelowHorizon = showBelow,
                nightMode = nightMode,
                magLimit = magLimit,
                fovDeg = fov,
                latDeg = observer?.latDeg,
                lonDeg = observer?.lonDeg,
                starCount = catalog.stars.size,
                constellationCount = catalog.constellations.size,
                deepSkyCount = catalog.deepSky.size,
                satelliteCount = catalog.satellites.size,
            ),
        actions = viewModel,
    )
}
