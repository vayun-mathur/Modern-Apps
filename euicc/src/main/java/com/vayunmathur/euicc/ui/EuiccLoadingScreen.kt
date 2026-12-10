package com.vayunmathur.euicc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.euicc.R
import com.vayunmathur.library.ui.AppBarSize
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRefresh

/**
 * Startup loading screen for `Route.Loading`: keeps [EuiccHomeScreen]'s top
 * app bar and toolbar actions (disabled while the eUICC channel is busy) inside
 * [AppScaffold] with `isRefreshing = true` over a clean empty body, so the app
 * never flashes "Set up an eSIM" before the initial eUICC profile query lands.
 */
@Composable
fun EuiccLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        size = AppBarSize.LargeFlexible,
        isRefreshing = true,
        refreshEnabled = false,
        actions = {
            IconButton(onClick = {}, enabled = false) { IconAdd() }
            IconButton(onClick = {}, enabled = false) { IconRefresh() }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
