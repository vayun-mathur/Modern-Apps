package com.vayunmathur.things.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconWidgets
import com.vayunmathur.things.R

/**
 * Startup loading screen for `Route.Loading`: keeps the Home top app bar,
 * disabled devices action, and scaffold refresh indicator visible while
 * persisted device pairings load, omitting the "No devices added" empty state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThingsLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(onClick = {}, enabled = false) { IconWidgets() }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Box(Modifier.fillMaxSize())
        }
    }
}
