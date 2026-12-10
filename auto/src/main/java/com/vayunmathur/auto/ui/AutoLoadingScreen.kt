package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.auto.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.appBarScrollBehavior

/**
 * Startup loading screen for `Route.Loading`: mirrors [AutoScreen]'s home
 * chrome (top app bar) inside [AppScaffold] with `isRefreshing = true` and a
 * clean empty body so no disconnected or empty status flashes before initial
 * session state synchronizes.
 */
@Composable
fun AutoLoadingScreen() {
    val scrollBehavior = appBarScrollBehavior()
    AppScaffold(
        title = stringResource(R.string.app_name),
        scrollBehavior = scrollBehavior,
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
