package com.vayunmathur.updater.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.appBarScrollBehavior
import com.vayunmathur.updater.R

/**
 * Startup loading screen for `Route.Loading`: keeps the System update top app
 * bar visible with the scaffold's refresh indicator while initial build and
 * preference state loads, leaving the content area clean with no empty or
 * unknown-build prompt.
 */
@Composable
fun UpdaterLoadingScreen() {
    val scrollBehavior = appBarScrollBehavior()
    val loadingStatus = stringResource(R.string.loading_status)
    AppScaffold(
        title = stringResource(R.string.app_name),
        scrollBehavior = scrollBehavior,
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .semantics {
                    contentDescription = loadingStatus
                    liveRegion = LiveRegionMode.Polite
                },
        )
    }
}
