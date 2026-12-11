package com.vayunmathur.networklocation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.networklocation.platform.NetworkLocationViewModel
import com.vayunmathur.networklocation.ui.NetworkLocationLoadingScreen
import com.vayunmathur.networklocation.ui.SetupScreen
import com.vayunmathur.networklocation.ui.StatusScreen

@Composable
fun Navigation(viewModel: NetworkLocationViewModel = viewModel()) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val allPresent by viewModel.allDatabasesPresent.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { if (allPresent) Route.Status else Route.Setup },
        )

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            NetworkLocationLoadingScreen()
        }
        entry<Route.Setup> {
            // reset() rather than add(): once the databases are installed there is nothing to go
            // back to, and leaving Setup on the stack would let Back return to a finished download.
            SetupScreen(
                onReady = {
                    viewModel.refresh()
                    backStack.reset(Route.Status)
                },
            )
        }
        entry<Route.Status> { StatusScreen() }
    }
}
