package com.vayunmathur.appstore.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.InstalledInfo
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.installer.InstallStage
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.LibraryUiState
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Text

/** Binds [AppStoreViewModel] to the stateless [LibraryScreen]. */
@Composable
fun LibraryPage(
    viewModel: AppStoreViewModel,
    onAppClick: (UnifiedApp) -> Unit,
    onOpenSources: () -> Unit = {},
) {
    val state by viewModel.library.collectAsState()
    LaunchedEffect(Unit) {
        if (state.lastCheckedAt == 0L) viewModel.checkForUpdates()
    }
    LibraryScreen(
        state = state,
        actions = viewModel,
        onAppClick = onAppClick,
        onOpenSources = onOpenSources,
    )
}

@Composable
internal fun UpdateRow(
    app: UnifiedApp,
    state: LibraryUiState,
    onAppClick: (UnifiedApp) -> Unit,
    onInstall: () -> Unit,
) {
    val stage = state.stages[app.packageName]
    AppRow(
        app = app,
        isInstalled = true,
        stage = stage,
        installedIcon = state.installedIcons[app.packageName],
        versionLabel = updateVersionLabel(app, state.installedInfos),
        showSummary = false,
        onClick = { onAppClick(app) },
        trailing = {
            Button(
                onClick = onInstall,
                enabled = stage == null || stage is InstallStage.Failed,
            ) {
                Text(stringResource(R.string.action_update))
            }
        },
        sharedKey = "appstore-app-${app.packageName}",
    )
}

@Composable
private fun updateVersionLabel(
    app: UnifiedApp,
    installedInfos: Map<String, InstalledInfo>,
): String? {
    val installed = installedInfos[app.packageName] ?: return null
    val old = installed.versionName?.takeIf { it.isNotBlank() } ?: return null
    val new = app.versionName?.takeIf { it.isNotBlank() } ?: return null
    return stringResource(R.string.version_update, old, new)
}
