package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Switch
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
) {
    val noneEnabled = AppSource.TOGGLEABLE.none { it in enabledSources }
    AppScaffold(topBar = {}) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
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
                )
            }
            if (statusMessage.isNotBlank()) {
                Text(
                    statusMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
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

@Composable
private fun SourceCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
    }
}
