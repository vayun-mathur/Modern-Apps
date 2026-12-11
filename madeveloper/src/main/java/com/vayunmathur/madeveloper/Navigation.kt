package com.vayunmathur.madeveloper

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.madeveloper.platform.MaDevViewModel
import com.vayunmathur.madeveloper.ui.registerDashboardEntries
import com.vayunmathur.madeveloper.ui.registerRepoEntries
import com.vayunmathur.madeveloper.ui.registerSecondaryEntries

/** Navigation for Developer. */
@Composable
fun Navigation(viewModel: MaDevViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Home },
        )
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.loadHome() }
    MainNavigation(backStack) {
        registerDashboardEntries(backStack, viewModel, context)
        registerSecondaryEntries(backStack, viewModel)
        registerRepoEntries(backStack, viewModel)
    }
}
