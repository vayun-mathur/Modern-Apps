package com.vayunmathur.podcasts.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.SearchIndexState
import java.text.NumberFormat
import java.util.Locale

/**
 * Compact Discover banner for downloading, updating, and monitoring the first-party
 * 853k-feed offline FTS5 podcast search directory with determinate progress.
 */
@Composable
fun OfflineSearchBanner(
    state: SearchIndexState,
    isSearching: Boolean,
    onAction: (PodcastAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.isInstalled && !state.isDownloading && !state.hasUpdate && !isSearching) {
        return
    }
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                state.isDownloading -> DownloadingBannerBody(state = state, onAction = onAction)
                !state.isInstalled -> NotInstalledBannerBody(state = state, onAction = onAction)
                state.hasUpdate -> UpdateAvailableBannerBody(state = state, onAction = onAction)
                else -> SearchingBannerBody(feedCount = state.installedFeedCount)
            }
        }
    }
}

@Composable
private fun DownloadingBannerBody(
    state: SearchIndexState,
    onAction: (PodcastAction) -> Unit,
) {
    Text(
        text = stringResource(R.string.offline_search_title),
        style = MaterialTheme.typography.titleSmall,
    )
    LinearProgressIndicator(
        progress = { state.progressFraction },
        modifier = Modifier.fillMaxWidth(),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val progressText =
            if (state.totalBytes > 0L) {
                val pct = (state.progressFraction * PERCENT_SCALE).toInt().coerceIn(0, PERCENT_SCALE)
                val doneMb = (state.downloadedBytes / BYTES_PER_MB).toInt()
                val totalMb = (state.totalBytes / BYTES_PER_MB).toInt().coerceAtLeast(1)
                stringResource(R.string.offline_search_progress_mb, pct, doneMb, totalMb)
            } else {
                stringResource(R.string.offline_search_downloading)
            }
        Text(
            text = progressText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { onAction(PodcastAction.CancelSearchIndexDownload) }) {
            Text(stringResource(R.string.offline_search_cancel))
        }
    }
}

@Composable
private fun NotInstalledBannerBody(
    state: SearchIndexState,
    onAction: (PodcastAction) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.offline_search_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = state.errorMessage ?: stringResource(R.string.offline_search_banner_desc),
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (state.errorMessage != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
        FilledTonalButton(
            onClick = { onAction(PodcastAction.DownloadSearchIndex) },
            enabled = !state.isChecking,
        ) {
            Text(stringResource(R.string.offline_search_download))
        }
    }
}

@Composable
private fun UpdateAvailableBannerBody(
    state: SearchIndexState,
    onAction: (PodcastAction) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.offline_search_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text =
                    stringResource(
                        R.string.offline_search_update_available,
                        state.latestManifest?.version.orEmpty(),
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        FilledTonalButton(onClick = { onAction(PodcastAction.DownloadSearchIndex) }) {
            Text(stringResource(R.string.offline_search_update))
        }
    }
}

@Composable
private fun SearchingBannerBody(feedCount: Long) {
    val formatted = NumberFormat.getIntegerInstance(Locale.US).format(feedCount)
    Text(
        text = stringResource(R.string.offline_search_searching_hint, formatted),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
    )
}

private const val BYTES_PER_MB = 1024L * 1024L
private const val PERCENT_SCALE = 100
