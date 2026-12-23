package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.youpipe.R

/**
 * Startup loading screen for `Route.Loading`: keeps the home search bar visible
 * inside [AppScaffold] with `isRefreshing = true` while leaving the body clean
 * (no empty-state text or skeleton placeholders) until initial local Room data
 * lands. Hosted inside `MainNavigation` (with `Route.Loading` keeping the bottom
 * navigation bar or expanded rail visible) so chrome stays anchored across load.
 */
@Composable
fun YouPipeLoadingScreen() {
    AppScaffold(
        title = "",
        search = ScaffoldSearch(
            query = "",
            onQueryChange = {},
            placeholder = stringResource(R.string.search),
            modifier = Modifier.focusProperties { canFocus = false },
        ),
        isRefreshing = true,
        refreshEnabled = false,
    ) { paddingValues ->
        Box(Modifier.fillMaxSize().padding(paddingValues))
    }
}
