package com.vayunmathur.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.launcher.platform.TvHomeViewModel
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.rememberLoadingNavBackStack

/**
 * TV navigation: Loading and Home — there is no launcher settings destination.
 * Phone `Navigation` is untouched — the two graphs share only the activity,
 * never a back stack.
 */
@Composable
fun TvNavigation(
    viewModel: TvHomeViewModel,
    onBackStackReady: (NavBackStack<TvRoute>) -> Unit = {},
) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack = rememberLoadingNavBackStack<TvRoute>(
        loading = TvRoute.Loading,
        ready = hasLoaded,
        target = { TvRoute.Home },
    )
    SideEffect { onBackStackReady(backStack) }
    MainNavigation(backStack) {
        entry<TvRoute.Loading>(metadata = LoadingPage()) {
            TvLauncherLoadingScreen(
                onOpenNetworkSettings = viewModel::openNetworkSettings,
            )
        }
        entry<TvRoute.Home> {
            TvHomePage(viewModel = viewModel)
        }
    }
}
