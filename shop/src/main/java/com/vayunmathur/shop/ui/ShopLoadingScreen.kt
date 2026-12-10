package com.vayunmathur.shop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ScaffoldSearch

/**
 * Startup loading screen for `Route.Loading`: keeps [SearchContent]'s search bar
 * chrome and the scaffold refresh indicator over a clean empty content area until
 * initial local profile, cart, and order stores hydrate.
 */
@Composable
fun ShopLoadingScreen(
    query: String = "",
    onQueryChange: (String) -> Unit = {},
) {
    AppScaffold(
        title = "",
        isRefreshing = true,
        refreshEnabled = false,
        search = ScaffoldSearch(
            query = query,
            onQueryChange = onQueryChange,
            placeholder = stringResource(UiR.string.search),
        ),
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
