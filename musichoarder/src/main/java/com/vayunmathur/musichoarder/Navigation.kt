package com.vayunmathur.musichoarder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.musichoarder.platform.HoarderViewModel
import com.vayunmathur.musichoarder.ui.registerHoarderDetailEntries
import com.vayunmathur.musichoarder.ui.registerHoarderDialogEntries
import com.vayunmathur.musichoarder.ui.registerHoarderTabEntries

/** Root navigation host wiring startup loading, primary tabs, detail screens, and dialog routes. */
@Composable
fun Navigation(viewModel: HoarderViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(Route.Loading, hasLoaded, target = { Route.Discover })

    MainNavigation(backStack) {
        registerHoarderTabEntries(backStack, viewModel, viewModel::dispatch)
        registerHoarderDetailEntries(backStack, viewModel, viewModel::dispatch)
        registerHoarderDialogEntries(backStack, viewModel, viewModel::dispatch)
    }
}
