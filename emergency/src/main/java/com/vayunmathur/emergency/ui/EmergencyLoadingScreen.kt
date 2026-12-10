package com.vayunmathur.emergency.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.LazyListScaffold

/**
 * Startup loading screen for `Route.Loading`: keeps [ViewInfoScreen]'s bar-less
 * scaffold and refresh indicator visible while persisted emergency info and
 * Health Connect records load, omitting the "No emergency info" empty state.
 */
@Composable
fun EmergencyLoadingScreen() {
    LazyListScaffold(
        isRefreshing = true,
        refreshEnabled = false,
    ) {}
}
