package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconWidgets
import com.vayunmathur.uniflix.R
import com.vayunmathur.library.ui.R as UiR

/**
 * Startup loading screen for `Route.Loading`: keeps the Home top app bar and
 * actions visible (inside `MainNavigation`'s bottom navigation bar with Home
 * selected) and shows the scaffold's refresh indicator over a clean empty
 * body while Home's local state (continue-watching, watchlist, and cached TMDB
 * rows) loads.
 */
@Composable
fun UniflixLoadingScreen(
    onOpenSearch: () -> Unit,
    onOpenAddons: () -> Unit,
) {
    val searchLabel = stringResource(UiR.string.search)
    val addonsLabel = stringResource(R.string.stream_addons)
    AppScaffold(
        isRefreshing = true,
        refreshEnabled = false,
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(
                onClick = onOpenSearch,
                modifier = Modifier.semantics { contentDescription = searchLabel },
            ) { IconSearch() }
            IconButton(
                onClick = onOpenAddons,
                modifier = Modifier.semantics { contentDescription = addonsLabel },
            ) { IconWidgets() }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
