package com.vayunmathur.networklocation.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.AppScaffold

/**
 * Startup loading screen for `Route.Loading`: keeps the home top app bar visible
 * with the scaffold's pull-to-refresh indicator while offline-database availability
 * is checked, leaving the content area clean with no setup or status flash.
 */
@Composable
fun NetworkLocationLoadingScreen() {
    AppScaffold(
        title = "Network Location",
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
