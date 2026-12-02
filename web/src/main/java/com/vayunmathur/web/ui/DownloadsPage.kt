package com.vayunmathur.web.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.Route
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.clearAllDownloads

/** Downloads host: collects entries and renders [DownloadsContent]. */
@Composable
fun DownloadsPage(
    viewModel: WebViewModel,
    backStack: NavBackStack<Route>,
) {
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoadedDownloads.collectAsStateWithLifecycle()
    DownloadsContent(
        downloads = downloads,
        hasLoaded = hasLoaded,
        onNavigateBack = { backStack.pop() },
        onClearAll = { viewModel.clearAllDownloads() },
    )
}
