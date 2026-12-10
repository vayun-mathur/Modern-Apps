package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.madeveloper.R

/**
 * Startup loading screen for `Route.Loading`: keeps the home Developer top app bar
 * and disabled refresh action visible with the scaffold's pull-to-refresh indicator
 * while initial cached or live home data loads, leaving the content area clean with
 * no empty state.
 */
@Composable
fun MaDeveloperLoadingScreen() {
    AppScaffold(
        isRefreshing = true,
        refreshEnabled = false,
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(onClick = {}, enabled = false) { IconRefresh() }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
