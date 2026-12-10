package com.vayunmathur.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ScaffoldSearch

/**
 * Startup loading content for `Route.Loading` inside [MusicTabsScreen]: keeps the
 * Songs search bar chrome and scaffold pull-to-refresh indicator visible while the
 * initial MediaStore read runs, without flashing an empty-library state.
 */
@Composable
fun MusicLoadingScreen() {
    LazyListScaffold(
        search = ScaffoldSearch(
            query = "",
            onQueryChange = {},
            placeholder = stringResource(UiR.string.search),
        ),
        isRefreshing = true,
        refreshEnabled = false,
    ) {}
}
