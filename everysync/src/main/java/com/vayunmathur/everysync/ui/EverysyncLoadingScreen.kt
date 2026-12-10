package com.vayunmathur.everysync.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.everysync.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings

/**
 * Startup loading screen for `Route.Loading`: keeps the home accounts chrome
 * (top bar, settings action, and add-account FAB) visible with the scaffold's
 * pull-to-refresh indicator while the accounts store emits its first snapshot,
 * leaving the content area clean with no empty state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EverysyncLoadingScreen(
    onOpenSettings: () -> Unit,
    onAddAccount: () -> Unit,
) {
    AppScaffold(
        isRefreshing = true,
        refreshEnabled = false,
        title = stringResource(R.string.accounts_title),
        actions = {
            IconButton(onClick = onOpenSettings) {
                IconSettings()
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddAccount) {
                IconAdd()
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
