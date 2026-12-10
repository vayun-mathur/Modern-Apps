package com.vayunmathur.cast.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.cast.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRefresh

/**
 * Startup loading screen for `Route.Loading`: keeps the Cast top app bar and
 * disabled refresh action visible with the scaffold's refresh indicator while
 * initial receiver discovery settles, leaving the content area clean with no
 * "No televisions found" prompt.
 */
@Composable
fun CastLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
        actions = {
            IconButton(onClick = {}, enabled = false) { IconRefresh() }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
