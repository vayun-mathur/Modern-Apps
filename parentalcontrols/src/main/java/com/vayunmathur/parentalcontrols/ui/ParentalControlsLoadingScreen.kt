package com.vayunmathur.parentalcontrols.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.parentalcontrols.R

/**
 * Startup loading screen for `Route.Loading`: keeps the Dashboard top app bar
 * and scaffold refresh indicator visible while initial supervision rules and
 * installed apps load, omitting rule rows and empty-state summaries.
 */
@Composable
fun ParentalControlsLoadingScreen() {
    LazyListScaffold(
        title = stringResource(R.string.dashboard_title),
        horizontalPadding = 0.dp,
        isRefreshing = true,
        refreshEnabled = false,
    ) {}
}
