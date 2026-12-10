package com.vayunmathur.globalesim.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.globalesim.R
import com.vayunmathur.library.ui.AppScaffold

/**
 * Startup loading screen for `Route.Loading`: keeps the Purchase top app bar
 * visible inside the tabbed bottom-navigation host with `isRefreshing = true`
 * and a clean empty body (no skeleton boxes, setup terms, or empty-state
 * prompt) while initial local account state loads.
 */
@Composable
fun GlobalEsimLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.purchase_title),
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
