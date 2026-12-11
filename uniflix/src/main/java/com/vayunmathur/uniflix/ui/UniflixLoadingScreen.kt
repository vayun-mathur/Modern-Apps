package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconWidgets
import com.vayunmathur.uniflix.R

/**
 * Startup loading screen for `Route.Loading`: keeps the Home top app bar and
 * actions visible (inside `MainNavigation`'s bottom navigation bar with Home
 * selected) and shows the scaffold's refresh indicator over a clean empty
 * body while initial local Room and DataStore state load.
 */
@Composable
fun UniflixLoadingScreen(
    onOpenSearch: () -> Unit,
    onOpenAddons: () -> Unit,
) {
    AppScaffold(
        isRefreshing = true,
        refreshEnabled = false,
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(onClick = onOpenSearch) { IconSearch() }
            IconButton(onClick = onOpenAddons) { IconWidgets() }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
