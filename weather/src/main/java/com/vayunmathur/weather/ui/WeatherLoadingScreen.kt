package com.vayunmathur.weather.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DrawerState
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalDrawerSheet
import com.vayunmathur.library.ui.ModalNavigationDrawer
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.homeLayoutForWidthDp
import com.vayunmathur.weather.domain.homeUsesPermanentLocationsPanel
import com.vayunmathur.weather.domain.locationsPanelWidthDp
import com.vayunmathur.weather.platform.LocationsUiState
import com.vayunmathur.weather.platform.WeatherActions
import com.vayunmathur.weather.ui.components.MainSearchBar
import kotlinx.coroutines.launch

/**
 * Startup loading screen for `Route.Loading`: keeps [HomeScreen]'s responsive
 * drawer / side-panel chrome, floating [MainSearchBar], and scaffold refresh
 * indicator visible while saved locations and cached forecast data hydrate
 * from Room, leaving the body clean with no empty-state prompt or placeholders.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeatherLoadingScreen(
    drawerState: DrawerState = rememberDrawerState(DrawerValue.Closed),
    onSearchLocation: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }
    BackHandler(enabled = drawerState.isOpen) { closeDrawer() }

    val drawerContent: @Composable () -> Unit = {
        LocationsScreen(
            state = LocationsUiState(rows = emptyList(), hasLoaded = false),
            actions = WeatherActions.Noop,
            onClose = closeDrawer,
            onSearchLocation = {
                closeDrawer()
                onSearchLocation()
            },
            onOpenSettings = {
                closeDrawer()
                onOpenSettings()
            },
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val availableWidthDp = maxWidth.value.toInt()
        val layout = homeLayoutForWidthDp(availableWidthDp)

        if (homeUsesPermanentLocationsPanel(layout)) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier =
                        Modifier
                            .width(locationsPanelWidthDp(availableWidthDp).dp)
                            .fillMaxHeight(),
                ) {
                    CompositionLocalProvider(LocalLocationsPanelPermanent provides true) {
                        drawerContent()
                    }
                }
                LoadingForecastScaffold(
                    drawerState = drawerState,
                    drawerToggleEnabled = false,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
            return@BoxWithConstraints
        }

        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    drawerContent()
                }
            },
        ) {
            LoadingForecastScaffold(
                drawerState = drawerState,
                drawerToggleEnabled = true,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LoadingForecastScaffold(
    drawerState: DrawerState,
    drawerToggleEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    AppScaffold(
        topBar = {},
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        isRefreshing = true,
        refreshEnabled = false,
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize()) {
            MainSearchBar(
                paddingValues = paddingValues,
                drawerState = drawerState,
                activeLocation = null,
                drawerToggleEnabled = drawerToggleEnabled,
                placeholderText = stringResource(R.string.app_name),
            )
        }
    }
}
