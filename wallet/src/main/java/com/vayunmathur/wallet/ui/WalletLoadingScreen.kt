package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.wallet.R

/**
 * Startup loading screen for `Route.Loading`: keeps the home pass-list chrome
 * (top app bar and import FAB) visible with the scaffold's pull-to-refresh
 * indicator while Room emits the initial passes snapshot, leaving the content
 * area clean with no empty state.
 */
@Composable
fun WalletLoadingScreen(
    onImport: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.app_name),
        floatingActionButton = {
            FloatingActionButton(onClick = onImport) { IconAdd() }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
