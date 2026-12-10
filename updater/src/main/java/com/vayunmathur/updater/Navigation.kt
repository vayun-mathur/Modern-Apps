package com.vayunmathur.updater

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.updater.platform.UpdaterViewModel
import com.vayunmathur.updater.ui.UpdaterLoadingScreen
import com.vayunmathur.updater.ui.UpdaterScreen

@Composable
fun Navigation(viewModel: UpdaterViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Home },
    )

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            UpdaterLoadingScreen()
        }
        entry<Route.Home> {
            UpdaterScreen(
                state = viewModel.state,
                onCheckNow = viewModel::checkNow,
                onAutoInstallChanged = viewModel::setAutoInstall,
                onMeteredAllowedChanged = viewModel::setMeteredAllowed,
            )
        }
    }
}
