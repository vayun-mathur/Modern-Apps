package com.vayunmathur.weather

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.weather.platform.WeatherViewModel
import com.vayunmathur.weather.ui.HomePage
import com.vayunmathur.weather.ui.SearchLocationPage
import com.vayunmathur.weather.ui.SettingsPage
import com.vayunmathur.weather.ui.WeatherLoadingScreen
import com.vayunmathur.weather.ui.WeatherMapPage

@Composable
fun Navigation(viewModel: WeatherViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Home() },
    )
    // No list-detail metadata: Home is not a list and the map is not its
    // detail, so every destination is a full-screen push. Marking both as
    // list panes squeezed the forecast into a narrow pane beside an empty
    // void on wide windows (same shape as web #864).
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            WeatherLoadingScreen(
                onSearchLocation = { backStack.add(Route.SearchLocation) },
                onOpenSettings = { backStack.add(Route.Settings) },
            )
        }
        entry<Route.Home> { HomePage(backStack, viewModel, it.locationId) }
        entry<Route.SearchLocation>(metadata = DialogPage()) { SearchLocationPage(backStack, viewModel) }
        entry<Route.Settings> { SettingsPage(backStack, viewModel) }
        entry<Route.WeatherMap> {
            WeatherMapPage(backStack, it.latitude, it.longitude, it.isoTime, it.metric)
        }
    }
}
