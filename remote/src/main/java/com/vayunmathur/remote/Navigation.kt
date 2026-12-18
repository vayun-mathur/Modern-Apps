package com.vayunmathur.remote

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.remote.platform.RemoteViewModel
import com.vayunmathur.remote.ui.registerDialogEntries
import com.vayunmathur.remote.ui.registerPrimaryEntries

/** Root phone navigation graph for `:remote`. */
@Composable
fun Navigation(viewModel: RemoteViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(Route.Loading, hasLoaded, { Route.DeviceList })
    val savedTvs by viewModel.savedTvs.collectAsStateWithLifecycle()
    val pendingOpen by viewModel.pendingOpenDeviceId.collectAsStateWithLifecycle()

    LaunchedEffect(hasLoaded, pendingOpen, savedTvs) {
        val target = pendingOpen ?: return@LaunchedEffect
        if (!hasLoaded) return@LaunchedEffect
        if (savedTvs.any { it.id == target }) {
            viewModel.connectTo(target)
            backStack.pushOrReplace(Route.Remote(target))
        }
        viewModel.consumeOpenDevice()
    }

    MainNavigation(backStack) {
        registerPrimaryEntries(viewModel, backStack)
        registerDialogEntries(viewModel, backStack)
    }
}
