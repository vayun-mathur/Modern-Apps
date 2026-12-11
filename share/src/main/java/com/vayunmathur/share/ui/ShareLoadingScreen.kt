package com.vayunmathur.share.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.share.R

/**
 * Startup loading screen for `Route.Loading`: keeps the Share top app bar
 * visible with the scaffold's refresh indicator while initial nearby-device
 * discovery settles, leaving the content area clean with no "No devices found"
 * prompt.
 */
@Composable
fun ShareLoadingScreen() {
    val scanningDesc = stringResource(R.string.share_scanning)
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .semantics { contentDescription = scanningDesc },
        )
    }
}
