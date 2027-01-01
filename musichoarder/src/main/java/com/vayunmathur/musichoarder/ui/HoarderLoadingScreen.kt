package com.vayunmathur.musichoarder.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.musichoarder.R

/** Startup loading screen for `Route.Loading` keeping top-bar chrome and refresh indicator active. */
@Composable
fun HoarderLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding))
    }
}
