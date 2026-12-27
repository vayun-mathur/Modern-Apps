package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.podcasts.R

/**
 * Startup loading screen for `Route.Loading`: keeps home top-bar chrome and scaffold
 * refresh indicator visible without flashing premature empty states.
 */
@Composable
fun PodcastsLoadingScreen(
    onOpenDownloads: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
        actions = {
            IconButton(onClick = onOpenDownloads) { IconDownload() }
            IconButton(onClick = onOpenSettings) { IconSettings() }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding))
    }
}
