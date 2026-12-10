package com.vayunmathur.backup.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.backup.R
import com.vayunmathur.library.ui.AppScaffold

/**
 * Startup loading screen for `Route.Loading`: keeps the home top app bar visible
 * with the scaffold's pull-to-refresh indicator while key and destination state
 * load, leaving the content area clean so onboarding never flashes for onboarded
 * users.
 */
@Composable
fun BackupLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
