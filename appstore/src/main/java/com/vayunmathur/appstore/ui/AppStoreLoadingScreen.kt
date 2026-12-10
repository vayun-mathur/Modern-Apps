package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.AppScaffold

/**
 * Startup loading screen for `Route.Loading`: matches [HomeScreen]'s chrome inside
 * `TabbedPagerScaffold` with the scaffold's refresh indicator over a clean empty content
 * area until initial local catalogue and library state finish loading.
 */
@Composable
fun AppStoreLoadingScreen() {
    AppScaffold(
        topBar = {},
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
