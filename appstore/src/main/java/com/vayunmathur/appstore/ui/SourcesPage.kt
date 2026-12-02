package com.vayunmathur.appstore.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.appstore.platform.AppStoreViewModel

/** Binds [AppStoreViewModel] to the stateless [SourcesScreen]. */
@Composable
fun SourcesPage(
    viewModel: AppStoreViewModel,
    onOpenTrust: () -> Unit = {},
) {
    val home by viewModel.home.collectAsState()
    val autoInstallUpdates by viewModel.autoInstallUpdates.collectAsState()
    val enabledSources by viewModel.enabledSources.collectAsState()
    val updateCheckStatus by viewModel.updateCheckStatus.collectAsState()

    // WorkManager state and the OS restriction flag are reads, not flows — pull
    // them every time the screen appears rather than polling for them.
    LaunchedEffect(Unit) { viewModel.refreshUpdateCheckStatus() }

    SourcesScreen(
        statusMessage = home.statusMessage,
        autoInstallUpdates = autoInstallUpdates,
        enabledSources = enabledSources,
        updateCheckStatus = updateCheckStatus,
        onOpenTrust = onOpenTrust,
        onAutoInstallUpdatesChange = { viewModel.setAutoInstallUpdates(it) },
        onSourceEnabledChange = { source, enabled -> viewModel.setSourceEnabled(source, enabled) },
    )
}
