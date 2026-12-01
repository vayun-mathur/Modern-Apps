package com.vayunmathur.web.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.web.R
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SingleChoiceDialog
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Scaffold
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.web.Route
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.platform.CacheMode
import com.vayunmathur.web.platform.SearchEngine
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.clearAllDownloads
import com.vayunmathur.web.platform.clearAllSiteData
import com.vayunmathur.web.platform.clearHistory
import com.vayunmathur.web.platform.updateBlockThirdParty
import com.vayunmathur.web.platform.updateCacheMode
import com.vayunmathur.web.platform.updateDesktopMode
import com.vayunmathur.web.platform.updateJsEnabled
import com.vayunmathur.web.platform.updateSearchBarAtBottom
import com.vayunmathur.web.platform.updateSearchEngine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(
    viewModel: WebViewModel,
    backStack: NavBackStack<Route>,
) {
    val context = LocalContext.current
    var showClearDataDialog by remember { mutableStateOf(false) }
    var showCacheDialog by remember { mutableStateOf(false) }
    var showSearchEngineDialog by remember { mutableStateOf(false) }

    val historyEntries by viewModel.history.collectAsStateWithLifecycle()
    val downloadEntries by viewModel.downloads.collectAsStateWithLifecycle()
    val storageCount by viewModel.storageInfos.collectAsStateWithLifecycle()
    val permCount by viewModel.sitePermissions.collectAsStateWithLifecycle()
    val installedCount by viewModel.installedSites.collectAsStateWithLifecycle()

    AppScaffold(
        title = stringResource(UiR.string.settings),
        backStack = backStack,
    ) { paddingValues ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(paddingValues)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            item {
                Text(stringResource(R.string.general), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }

            item {
                SettingsRow(
                    title = stringResource(R.string.search_engine),
                    supportingText = viewModel.searchEngine.displayName,
                    onClick = { showSearchEngineDialog = true },
                )
            }

            item {
                SettingsRow(
                    title = stringResource(R.string.cache_mode),
                    supportingText = "${viewModel.cacheMode.title} — ${viewModel.cacheMode.description}",
                    onClick = { showCacheDialog = true },
                )
            }

            item {
                SettingsSwitchRow(
                    title = stringResource(R.string.toolbar_at_bottom),
                    supportingText = stringResource(R.string.keeps_the_address_bar_within_thumb_reach),
                    checked = viewModel.searchBarAtBottom,
                    onCheckedChange = { viewModel.updateSearchBarAtBottom(it) },
                )
            }

            item {
                SettingsSwitchRow(
                    title = stringResource(R.string.javascript),
                    supportingText = stringResource(R.string.required_by_most_sites),
                    checked = viewModel.jsEnabled,
                    onCheckedChange = { viewModel.updateJsEnabled(it) },
                )
            }

            item {
                SettingsSwitchRow(
                    title = stringResource(R.string.block_third_party_cookies),
                    supportingText = stringResource(R.string.may_break_logins),
                    checked = viewModel.blockThirdPartyCookies,
                    onCheckedChange = { viewModel.updateBlockThirdParty(it) },
                )
            }

            item {
                SettingsSwitchRow(
                    title = stringResource(R.string.desktop_mode),
                    supportingText = stringResource(R.string.request_desktop_site),
                    checked = viewModel.desktopMode,
                    onCheckedChange = { viewModel.updateDesktopMode(it) },
                )
            }

            item {
                SettingsRow(
                    title = stringResource(R.string.shields),
                    supportingText = stringResource(
                        when (viewModel.shields.level) {
                            com.vayunmathur.web.domain.ShieldLevel.OFF -> R.string.shields_level_off_desc
                            com.vayunmathur.web.domain.ShieldLevel.STANDARD -> R.string.shields_level_standard_desc
                            else -> R.string.shields_level_aggressive_desc
                        }
                    ),
                    onClick = { backStack.add(Route.Shields) },
                )
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }

            item {
                Text(stringResource(R.string.privacy_data), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }

            item {
                SettingsRow(
                    title = stringResource(R.string.clear_browsing_data),
                    supportingText = stringResource(R.string.cookies_cache_history_storage_permission),
                    onClick = { showClearDataDialog = true },
                )
            }

            item {
                SettingsRow(
                    title = stringResource(R.string.site_data),
                    supportingText = stringResource(R.string.sites_permission_grants, storageCount.size, permCount.size),
                    onClick = { backStack.add(Route.SiteData) },
                )
            }

            item {
                SettingsRow(
                    title = stringResource(R.string.history),
                    supportingText = pluralStringResource(R.plurals.entries, historyEntries.size, historyEntries.size),
                    onClick = { backStack.add(Route.History) },
                )
            }

            item {
                SettingsRow(
                    title = stringResource(R.string.downloads),
                    supportingText = pluralStringResource(R.plurals.files, downloadEntries.size, downloadEntries.size),
                    onClick = { backStack.add(Route.Downloads) },
                )
            }

            item {
                SettingsRow(
                    title = stringResource(R.string.installed_apps),
                    supportingText = pluralStringResource(R.plurals.pwas, installedCount.size, installedCount.size),
                    onClick = { backStack.add(Route.InstalledSites) },
                )
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }

            item {
                Text(stringResource(R.string.about), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }

            item {
                SettingsRow(
                    title = stringResource(R.string.app_name),
                )
            }

            item {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.padding(16.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.engine, WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" } ?: "System WebView"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        }
    }

    if (showCacheDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.cache_mode),
            options = CacheMode.entries,
            selected = viewModel.cacheMode,
            label = { it.title },
            supportingLabel = { it.description },
            onSelect = { viewModel.updateCacheMode(it) },
            onDismiss = { showCacheDialog = false },
        )
    }

    if (showSearchEngineDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.search_engine),
            options = SearchEngine.PICKABLE,
            selected = viewModel.searchEngine,
            label = { it.displayName },
            supportingLabel = { it.homepage },
            onSelect = { viewModel.updateSearchEngine(it) },
            onDismiss = { showSearchEngineDialog = false },
        )
    }

    if (showClearDataDialog) {
        ConfirmDialog(
            title = stringResource(R.string.clear_browsing_data_2),
            message = stringResource(R.string.clears_cookies_cache_storage_history_dow),
            confirmLabel = stringResource(UiR.string.clear),
            dismissLabel = stringResource(UiR.string.cancel),
            destructive = true,
            onConfirm = {
                try { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() } catch (_: Exception) {}
                try { WebStorage.getInstance().deleteAllData() } catch (_: Exception) {}
                try { WebView(context).clearCache(true) } catch (_: Exception) {}
                viewModel.clearHistory()
                viewModel.clearAllDownloads()
                viewModel.clearAllSiteData()
            },
            onDismiss = { showClearDataDialog = false },
        )
    }
}
