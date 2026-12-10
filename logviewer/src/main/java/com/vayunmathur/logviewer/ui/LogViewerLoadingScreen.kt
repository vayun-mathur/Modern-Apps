package com.vayunmathur.logviewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.appBarScrollBehavior
import com.vayunmathur.logviewer.R

/**
 * Startup loading screen for `Route.Loading`: keeps the Log Viewer top app bar
 * visible with the scaffold's refresh indicator while the initial logcat buffer
 * or error report loads off the main thread, leaving the content area clean with
 * no empty-log or error prompt.
 */
@Composable
fun LogViewerLoadingScreen() {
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
