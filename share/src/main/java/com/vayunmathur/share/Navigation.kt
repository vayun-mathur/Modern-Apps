package com.vayunmathur.share

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.share.platform.ShareViewModel
import com.vayunmathur.share.ui.ShareLoadingScreen
import com.vayunmathur.share.ui.ShareSendPage

@Composable
fun Navigation(viewModel: ShareViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Share },
    )
    // Start nearby discovery on launch: Route.Loading resolves as soon as local
    // outgoing-URI state hydrates, while Route.Share stays in its active scanning
    // state (AppScaffold isRefreshing = true) as discovery runs.
    DisposableEffect(viewModel) {
        viewModel.startScan()
        onDispose { viewModel.stopScan() }
    }
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            ShareLoadingScreen()
        }
        entry<Route.Share> {
            ShareSendPage(viewModel)
        }
    }
}
