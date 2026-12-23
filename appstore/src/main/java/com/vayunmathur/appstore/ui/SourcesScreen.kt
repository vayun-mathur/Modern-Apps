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
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text

/**
 * Stateless sources screen: which sources the store talks to at all, listed in
 * [AppSource.PRIORITY] order. The source list is fixed — see [DefaultRepos] for
 * why nothing can be added to it.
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
    onBack: () -> Unit = {},
) {
    val noneEnabled = AppSource.TOGGLEABLE.none { it in enabledSources }
    AppScaffold(
        title = stringResource(R.string.nav_sources),
        onNavigateBack = onBack,
        alignment = AppBarAlignment.Start,
    ) { padding ->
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
                for (source in AppSource.PRIORITY) {
                    // Watch Faces is a first-party source like Modern Apps,
                    // but it exists only while a watch is connected: with no
                    // watch there is nothing it could install to, so the
                    // option itself is hidden.
                    if (source == AppSource.WATCH_FACES && !watchConnected) continue
                    SourceCard(
                        title = sourceTitle(source),
                        subtitle = sourceSubtitle(source),
                        enabled = source in enabledSources,
                        onEnabledChange = { onSourceEnabledChange(source, it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun sourceTitle(source: AppSource): String = when (source) {
    AppSource.MODERN_APPS -> stringResource(R.string.source_modern_apps)
    AppSource.PROPRIETARY -> stringResource(R.string.source_chip_proprietary)
    AppSource.WATCH_FACES -> stringResource(R.string.source_chip_watch_faces)
    AppSource.ACCRESCENT -> stringResource(R.string.source_chip_accrescent)
    AppSource.FDROID -> stringResource(R.string.source_chip_fdroid)
    AppSource.IZZY -> stringResource(R.string.source_chip_izzy)
    AppSource.PLAYSTORE -> stringResource(R.string.source_play)
}

@Composable
private fun sourceSubtitle(source: AppSource): String = when (source) {
    AppSource.MODERN_APPS -> ModernAppsRepo.PROJECT_URL
    AppSource.PROPRIETARY -> DefaultRepos.PROPRIETARY.url
    AppSource.WATCH_FACES -> stringResource(R.string.source_watch_faces_summary)
    AppSource.ACCRESCENT -> AccrescentRepo.REPOSITORY_URL
    AppSource.FDROID -> DefaultRepos.FDROID.url
    AppSource.IZZY -> DefaultRepos.IZZY.url
    AppSource.PLAYSTORE -> "play.google.com"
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
