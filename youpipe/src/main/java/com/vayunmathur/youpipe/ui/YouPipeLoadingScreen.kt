package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ScaffoldSearch

/**
 * Startup loading screen for `Route.Loading`: keeps the home search bar visible
 * inside [AppScaffold] with `isRefreshing = true` while leaving the body clean
 * (no empty-state text or skeleton placeholders) until initial local Room data
 * lands. Hosted inside `TabbedPagerScaffold(loadingRoute = Route.Loading)` so
 * the bottom navigation bar (or rail on expanded widths) stays visible.
 */
@Composable
fun YouPipeLoadingScreen() {
    AppScaffold(
        title = "",
        search = ScaffoldSearch(
            query = "",
            onQueryChange = {},
            placeholder = stringResource(UiR.string.search),
            modifier = Modifier.focusProperties { canFocus = false },
        ),
        isRefreshing = true,
        refreshEnabled = false,
    ) { paddingValues ->
        Box(Modifier.fillMaxSize().padding(paddingValues))
    }
}
