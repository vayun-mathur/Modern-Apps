package com.vayunmathur.watch.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.watch.R

/**
 * Startup loading screen for `Route.Loading`: keeps the Watch home app bar and
 * scaffold refresh indicator visible while the conduit service initializes,
 * leaving the content body clean without flashing empty-state copy.
 */
@Composable
fun WatchLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
        )
    }
}
