package com.vayunmathur.web.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.Route
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.updateBlockThirdParty
import com.vayunmathur.web.platform.updateDesktopMode
import com.vayunmathur.web.platform.updateJsEnabled
import com.vayunmathur.web.platform.updateSearchBarAtBottom

/** Settings host: collects counts and renders [SettingsContent]. */
@Composable
fun SettingsPage(
    viewModel: WebViewModel,
    backStack: NavBackStack<Route>,
    onRequestClearBrowsingData: () -> Unit = { backStack.add(Route.ClearBrowsingDataDialog) },
    onRequestCacheMode: () -> Unit = { backStack.add(Route.CacheModeDialog) },
    onRequestSearchEngine: () -> Unit = { backStack.add(Route.SearchEngineDialog) },
) {
    val historyEntries by viewModel.history.collectAsStateWithLifecycle()
    val downloadEntries by viewModel.downloads.collectAsStateWithLifecycle()
    val storageCount by viewModel.storageInfos.collectAsStateWithLifecycle()
    val permCount by viewModel.sitePermissions.collectAsStateWithLifecycle()
    val installedCount by viewModel.installedSites.collectAsStateWithLifecycle()
    SettingsContent(
        searchEngineLabel = viewModel.searchEngine.displayName,
        cacheModeLabel = "${viewModel.cacheMode.title} — ${viewModel.cacheMode.description}",
        shieldsLevel = viewModel.shields.level,
        searchBarAtBottom = viewModel.searchBarAtBottom,
        jsEnabled = viewModel.jsEnabled,
        blockThirdPartyCookies = viewModel.blockThirdPartyCookies,
        desktopMode = viewModel.desktopMode,
        historyCount = historyEntries.size,
        downloadCount = downloadEntries.size,
        storageCount = storageCount.size,
        permissionCount = permCount.size,
        installedCount = installedCount.size,
        onNavigateBack = { backStack.pop() },
        onRequestSearchEngine = onRequestSearchEngine,
        onRequestCacheMode = onRequestCacheMode,
        onSearchBarAtBottomChange = { viewModel.updateSearchBarAtBottom(it) },
        onJsEnabledChange = { viewModel.updateJsEnabled(it) },
        onBlockThirdPartyChange = { viewModel.updateBlockThirdParty(it) },
        onDesktopModeChange = { viewModel.updateDesktopMode(it) },
        onOpenShields = { backStack.add(Route.Shields) },
        onRequestClearBrowsingData = onRequestClearBrowsingData,
        onOpenSiteData = { backStack.add(Route.SiteData) },
        onOpenHistory = { backStack.add(Route.History) },
        onOpenDownloads = { backStack.add(Route.Downloads) },
        onOpenInstalledSites = { backStack.add(Route.InstalledSites) },
    )
}
