package com.vayunmathur.photos.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.Route

/**
 * Startup loading screen for `Route.Loading`: keeps the gallery search bar and
 * bottom navigation chrome visible with the scaffold's pull-to-refresh loading
 * indicator while initial Room/MediaStore rows load, without flashing an empty state.
 */
@Composable
fun PhotosLoadingScreen(backStack: NavBackStack<Route>) {
    AppScaffold(
        title = "",
        search = ScaffoldSearch(
            query = "",
            onQueryChange = {},
            placeholder = stringResource(UiR.string.search),
        ),
        bottomBar = { NavigationBar(Route.Loading, backStack) },
        isRefreshing = true,
        refreshEnabled = false,
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        )
    }
}
