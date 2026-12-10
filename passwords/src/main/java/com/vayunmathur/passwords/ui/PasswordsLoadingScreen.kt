package com.vayunmathur.passwords.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.util.dropsAway

/**
 * Startup loading screen for `Route.Loading`: keeps the home vault chrome
 * (search bar, settings action, and add FAB) visible with the scaffold's
 * pull-to-refresh indicator while the encrypted Room database emits its first
 * rows, leaving the content area clean with no empty state.
 */
@Composable
fun PasswordsLoadingScreen(
    onOpenSettings: () -> Unit,
    onAddPassword: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    AppScaffold(
        title = stringResource(UiR.string.search),
        search = ScaffoldSearch(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = stringResource(UiR.string.search),
        ),
        actions = {
            IconButton(onClick = onOpenSettings) { IconSettings() }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddPassword,
                modifier = Modifier.dropsAway(),
            ) {
                IconAdd()
            }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { paddingValues ->
        Box(Modifier.fillMaxSize().padding(paddingValues))
    }
}
