package com.vayunmathur.podcasts.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.library.ui.SettingsScope
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.PodcastsPrefs
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.PodcastsSettingsState
import com.vayunmathur.podcasts.platform.SearchIndexState
import java.text.NumberFormat
import java.util.Locale

/** Settings screen built strictly with the shared [SettingsPage] DSL. */
@Composable
fun SettingsScreen(
    settings: PodcastsSettingsState,
    onAction: (PodcastAction) -> Unit,
    launchers: PodcastsSafLaunchers,
    onBack: () -> Unit,
    searchIndex: SearchIndexState = SearchIndexState(),
) {
    val backSecondsFormat = stringResource(R.string.settings_seconds_format, settings.skipBackSeconds)
    val fwdSecondsFormat = stringResource(R.string.settings_seconds_format, settings.skipForwardSeconds)
    val secTemplate = stringResource(R.string.settings_seconds_format, 15)
    SettingsPage(
        title = stringResource(R.string.settings_title),
        onNavigateBack = onBack,
    ) {
        Section(title = stringResource(R.string.settings_section_playback)) {
            Choice(
                title = stringResource(R.string.settings_default_speed),
                selected = settings.defaultSpeed,
                options = PlaybackDomain.SPEED_PRESETS,
                label = PlaybackDomain::formatSpeed,
                onSelect = { onAction(PodcastAction.UpdateSettings(defaultSpeed = it)) },
            )
            Choice(
                title = stringResource(R.string.settings_skip_back),
                description = backSecondsFormat,
                selected = settings.skipBackSeconds,
                options = PodcastsPrefs.SKIP_BACK_OPTIONS,
                label = { sec -> secTemplate.replace("15", sec.toString()) },
                onSelect = { onAction(PodcastAction.UpdateSettings(skipBackSeconds = it)) },
            )
            Choice(
                title = stringResource(R.string.settings_skip_forward),
                description = fwdSecondsFormat,
                selected = settings.skipForwardSeconds,
                options = PodcastsPrefs.SKIP_FORWARD_OPTIONS,
                label = { sec -> secTemplate.replace("15", sec.toString()) },
                onSelect = { onAction(PodcastAction.UpdateSettings(skipForwardSeconds = it)) },
            )
        }
        Section(title = stringResource(R.string.settings_section_offline_search)) {
            OfflineSearchSettingsItems(searchIndex = searchIndex, onAction = onAction)
        }
        Section(title = stringResource(R.string.settings_section_downloads)) {
            Toggle(
                title = stringResource(R.string.settings_auto_delete_played),
                description = stringResource(R.string.settings_auto_delete_played_desc),
                checked = settings.autoDeletePlayed,
                onCheckedChange = { onAction(PodcastAction.UpdateSettings(autoDeletePlayed = it)) },
            )
        }
        Section(title = stringResource(R.string.settings_section_subscriptions)) {
            Action(
                title = stringResource(R.string.import_opml),
                description = stringResource(R.string.settings_import_opml_desc),
                onClick = launchers.onImportOpml,
            )
            Action(
                title = stringResource(R.string.export_opml),
                description = stringResource(R.string.settings_export_opml_desc),
                onClick = launchers.onExportOpml,
            )
        }
    }
}

@Composable
private fun SettingsScope.OfflineSearchSettingsItems(
    searchIndex: SearchIndexState,
    onAction: (PodcastAction) -> Unit,
) {
    val statusText =
        when {
            searchIndex.isDownloading && searchIndex.totalBytes > 0L -> {
                val pct = (searchIndex.progressFraction * PERCENT_SCALE).toInt().coerceIn(0, PERCENT_SCALE)
                val doneMb = (searchIndex.downloadedBytes / BYTES_PER_MB).toInt()
                val totalMb = (searchIndex.totalBytes / BYTES_PER_MB).toInt().coerceAtLeast(1)
                stringResource(R.string.offline_search_progress_mb, pct, doneMb, totalMb)
            }
            searchIndex.isDownloading -> stringResource(R.string.offline_search_downloading)
            searchIndex.isInstalled -> {
                val formattedCount =
                    NumberFormat.getIntegerInstance(Locale.US).format(searchIndex.installedFeedCount)
                stringResource(
                    R.string.offline_search_installed_summary,
                    formattedCount,
                    searchIndex.installedVersion,
                )
            }
            else -> stringResource(R.string.offline_search_not_installed)
        }
    Info(
        title = stringResource(R.string.offline_search_title),
        value = statusText,
    )
    if (searchIndex.isDownloading) {
        Action(
            title = stringResource(R.string.offline_search_cancel),
            description = statusText,
            onClick = { onAction(PodcastAction.CancelSearchIndexDownload) },
        )
    } else if (searchIndex.isInstalled) {
        val hasUpdate = searchIndex.hasUpdate
        Action(
            title =
                stringResource(
                    if (hasUpdate) R.string.offline_search_update else R.string.offline_search_check_update,
                ),
            description =
                if (hasUpdate) {
                    stringResource(
                        R.string.offline_search_update_available,
                        searchIndex.latestManifest?.version.orEmpty(),
                    )
                } else {
                    stringResource(R.string.offline_search_check_update_desc)
                },
            enabled = !searchIndex.isChecking,
            onClick = {
                val act =
                    if (hasUpdate) {
                        PodcastAction.DownloadSearchIndex
                    } else {
                        PodcastAction.CheckSearchIndexManifest
                    }
                onAction(act)
            },
        )
        DestructiveAction(
            title = stringResource(R.string.offline_search_remove),
            description = stringResource(R.string.offline_search_remove_desc),
            confirmMessage = stringResource(R.string.offline_search_remove_confirm),
            onConfirm = { onAction(PodcastAction.RemoveSearchIndex) },
        )
    } else {
        Action(
            title = stringResource(R.string.offline_search_download),
            description = stringResource(R.string.offline_search_download_desc),
            enabled = !searchIndex.isChecking,
            onClick = { onAction(PodcastAction.DownloadSearchIndex) },
        )
    }
    searchIndex.errorMessage?.let { err -> Footer(err) }
}

private const val BYTES_PER_MB = 1024L * 1024L
private const val PERCENT_SCALE = 100
