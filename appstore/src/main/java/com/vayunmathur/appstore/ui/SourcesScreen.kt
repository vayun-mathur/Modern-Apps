package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.ModernAppsRepo
import com.vayunmathur.appstore.data.accrescent.AccrescentRepo
import com.vayunmathur.appstore.platform.UpdateCheckStatus
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text

/**
 * Stateless sources screen: which sources the store talks to at all.
 * The source list is fixed — see [DefaultRepos] for why nothing can be added to it.
 */
@Composable
fun SourcesScreen(
    statusMessage: String = "",
    autoInstallUpdates: Boolean = false,
    enabledSources: Set<AppSource> = emptySet(),
    updateCheckStatus: UpdateCheckStatus = UpdateCheckStatus(),
    onAutoInstallUpdatesChange: (Boolean) -> Unit = {},
    onSourceEnabledChange: (AppSource, Boolean) -> Unit = { _, _ -> },
    /** Watch Faces appears as a source only while a watch is connected. */
    watchConnected: Boolean = false,
) {
    val noneEnabled = AppSource.TOGGLEABLE.none { it in enabledSources }
    AppScaffold(topBar = {}) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (noneEnabled) {
                    Text(
                        stringResource(R.string.sources_all_disabled),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (statusMessage.isNotBlank()) {
                    Text(
                        statusMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Card(Modifier.fillMaxWidth()) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.setting_auto_install_updates_title),
                        supportingText = stringResource(R.string.setting_auto_install_updates_summary),
                        checked = autoInstallUpdates,
                        onCheckedChange = onAutoInstallUpdatesChange,
                    )
                }
                UpdateCheckStatusCard(status = updateCheckStatus)
                SourceCard(
                    title = stringResource(R.string.source_modern_apps),
                    subtitle = ModernAppsRepo.PROJECT_URL,
                    enabled = AppSource.MODERN_APPS in enabledSources,
                    onEnabledChange = { onSourceEnabledChange(AppSource.MODERN_APPS, it) },
                )
                SourceCard(
                    title = stringResource(R.string.source_chip_fdroid),
                    subtitle = DefaultRepos.FDROID.url,
                    enabled = AppSource.FDROID in enabledSources,
                    onEnabledChange = { onSourceEnabledChange(AppSource.FDROID, it) },
                )
                SourceCard(
                    title = stringResource(R.string.source_chip_izzy),
                    subtitle = DefaultRepos.IZZY.url,
                    enabled = AppSource.IZZY in enabledSources,
                    onEnabledChange = { onSourceEnabledChange(AppSource.IZZY, it) },
                )
                SourceCard(
                    title = stringResource(R.string.source_chip_proprietary),
                    subtitle = DefaultRepos.PROPRIETARY.url,
                    enabled = AppSource.PROPRIETARY in enabledSources,
                    onEnabledChange = { onSourceEnabledChange(AppSource.PROPRIETARY, it) },
                )
                // Watch Faces is a first-party source like Modern Apps,
                // but it exists only while a watch is connected: with no
                // watch there is nothing it could install to, so the
                // option itself is hidden.
                if (watchConnected) {
                    SourceCard(
                        title = stringResource(R.string.source_chip_watch_faces),
                        subtitle = stringResource(R.string.source_watch_faces_summary),
                        enabled = AppSource.WATCH_FACES in enabledSources,
                        onEnabledChange = { onSourceEnabledChange(AppSource.WATCH_FACES, it) },
                    )
                }
                SourceCard(
                    title = stringResource(R.string.source_play),
                    subtitle = "play.google.com",
                    enabled = AppSource.PLAYSTORE in enabledSources,
                    onEnabledChange = { onSourceEnabledChange(AppSource.PLAYSTORE, it) },
                )
                SourceCard(
                    title = stringResource(R.string.source_chip_accrescent),
                    subtitle = AccrescentRepo.REPOSITORY_URL,
                    enabled = AppSource.ACCRESCENT in enabledSources,
                    onEnabledChange = { onSourceEnabledChange(AppSource.ACCRESCENT, it) },
                )
            }
        }
    }
}

@Composable
private fun SourceCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        SettingsSwitchRow(
            title = title,
            supportingText = subtitle,
            checked = enabled,
            onCheckedChange = onEnabledChange,
        )
    }
}
