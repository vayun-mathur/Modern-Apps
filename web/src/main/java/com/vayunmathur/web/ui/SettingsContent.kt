package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.web.R
import com.vayunmathur.web.domain.ShieldLevel

/**
 * Stateless browser-settings body. Split out of [SettingsPage] so
 * screenshot captures render it from literal values.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsContent(
    searchEngineLabel: String,
    cacheModeLabel: String,
    shieldsLevel: ShieldLevel?,
    searchBarAtBottom: Boolean,
    jsEnabled: Boolean,
    blockThirdPartyCookies: Boolean,
    desktopMode: Boolean,
    historyCount: Int,
    downloadCount: Int,
    storageCount: Int,
    permissionCount: Int,
    installedCount: Int,
    onNavigateBack: () -> Unit,
    onRequestSearchEngine: () -> Unit = {},
    onRequestCacheMode: () -> Unit = {},
    onSearchBarAtBottomChange: (Boolean) -> Unit = {},
    onJsEnabledChange: (Boolean) -> Unit = {},
    onBlockThirdPartyChange: (Boolean) -> Unit = {},
    onDesktopModeChange: (Boolean) -> Unit = {},
    onOpenShields: () -> Unit = {},
    onRequestClearBrowsingData: () -> Unit = {},
    onOpenSiteData: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenInstalledSites: () -> Unit = {},
) {
    AppScaffold(
        title = stringResource(UiR.string.settings),
        navigationIcon = { IconNavigation(onNavigateBack) },
    ) { paddingValues ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(paddingValues)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                item {
                    Text(
                        stringResource(R.string.general),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .semantics { heading() },
                    )
                }
                item {
                    SettingsRow(
                        title = stringResource(R.string.search_engine),
                        supportingText = searchEngineLabel,
                        onClick = onRequestSearchEngine,
                    )
                }
                item {
                    SettingsRow(
                        title = stringResource(R.string.cache_mode),
                        supportingText = cacheModeLabel,
                        onClick = onRequestCacheMode,
                    )
                }
                item {
                    SettingsSwitchRow(
                        title = stringResource(R.string.toolbar_at_bottom),
                        supportingText = stringResource(R.string.keeps_the_address_bar_within_thumb_reach),
                        checked = searchBarAtBottom,
                        onCheckedChange = onSearchBarAtBottomChange,
                    )
                }
                item {
                    SettingsSwitchRow(
                        title = stringResource(R.string.javascript),
                        supportingText = stringResource(R.string.required_by_most_sites),
                        checked = jsEnabled,
                        onCheckedChange = onJsEnabledChange,
                    )
                }
                item {
                    SettingsSwitchRow(
                        title = stringResource(R.string.block_third_party_cookies),
                        supportingText = stringResource(R.string.may_break_logins),
                        checked = blockThirdPartyCookies,
                        onCheckedChange = onBlockThirdPartyChange,
                    )
                }
                item {
                    SettingsSwitchRow(
                        title = stringResource(R.string.desktop_mode),
                        supportingText = stringResource(R.string.request_desktop_site),
                        checked = desktopMode,
                        onCheckedChange = onDesktopModeChange,
                    )
                }
                item {
                    SettingsRow(
                        title = stringResource(R.string.shields),
                        supportingText = stringResource(
                            when (shieldsLevel) {
                                ShieldLevel.OFF -> R.string.shields_level_off_desc
                                ShieldLevel.STANDARD -> R.string.shields_level_standard_desc
                                else -> R.string.shields_level_aggressive_desc
                            },
                        ),
                        onClick = onOpenShields,
                    )
                }
                item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                item {
                    Text(
                        stringResource(R.string.privacy_data),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .semantics { heading() },
                    )
                }
                item {
                    SettingsRow(
                        title = stringResource(R.string.clear_browsing_data),
                        supportingText = stringResource(R.string.cookies_cache_history_storage_permission),
                        onClick = onRequestClearBrowsingData,
                    )
                }
                item {
                    SettingsRow(
                        title = stringResource(R.string.site_data),
                        supportingText = stringResource(R.string.sites_permission_grants, storageCount, permissionCount),
                        onClick = onOpenSiteData,
                    )
                }
                item {
                    SettingsRow(
                        title = stringResource(R.string.history),
                        supportingText = pluralStringResource(R.plurals.entries, historyCount, historyCount),
                        onClick = onOpenHistory,
                    )
                }
                item {
                    SettingsRow(
                        title = stringResource(R.string.downloads),
                        supportingText = pluralStringResource(R.plurals.files, downloadCount, downloadCount),
                        onClick = onOpenDownloads,
                    )
                }
                item {
                    SettingsRow(
                        title = stringResource(R.string.installed_apps),
                        supportingText = pluralStringResource(R.plurals.pwas, installedCount, installedCount),
                        onClick = onOpenInstalledSites,
                    )
                }
            }
        }
    }
}
