package com.vayunmathur.networklocation.ui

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
import com.vayunmathur.networklocation.R

/**
 * Startup loading screen for `Route.Loading`: keeps the home top app bar visible
 * with the scaffold's pull-to-refresh indicator while offline-database availability
 * is checked, leaving the content area clean with no setup or status flash.
 */
@Composable
fun NetworkLocationLoadingScreen() {
    val checkingLabel = stringResource(R.string.checking_databases)
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .semantics {
                    contentDescription = checkingLabel
                    liveRegion = LiveRegionMode.Polite
                },
        )
    }
}
