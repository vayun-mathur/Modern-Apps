package com.vayunmathur.cast

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.cast.platform.CastViewModel
import com.vayunmathur.cast.ui.CastLoadingScreen
import com.vayunmathur.cast.ui.CastScreen
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun Navigation(viewModel: CastViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Cast },
    )
    // The mDNS browse is tied to the navigation host being on screen: startScan()
    // resolves Route.Loading immediately with isScanning = true so Route.Cast
    // renders its active scanning state right away while discovery runs.
    DisposableEffect(viewModel) {
        viewModel.startScan()
        onDispose { viewModel.stopScan() }
    }
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) { CastLoadingScreen() }
        entry<Route.Cast> { CastScreen(viewModel) }
    }
}
