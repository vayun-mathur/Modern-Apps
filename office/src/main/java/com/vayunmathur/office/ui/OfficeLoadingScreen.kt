package com.vayunmathur.office.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.office.R

/**
 * Startup loading screen for `Route.Loading`: keeps the Office home top app bar
 * while initial local state resolves, showing the scaffold's refresh indicator
 * over an empty content area.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfficeLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad))
    }
}
