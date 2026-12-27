package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.PodcastsUiState
import com.vayunmathur.podcasts.ui.components.EpisodeRow

/** Offline episode downloads screen with storage summary, progress rows, and bulk cleanup. */
@Composable
fun DownloadsScreen(
    state: PodcastsUiState,
    onAction: (PodcastAction) -> Unit,
    onOpenEpisode: (String) -> Unit,
    onBack: () -> Unit,
) {
    val downloadedCount = state.downloads.count { it.downloadStatus == DownloadStatus.DOWNLOADED }
    val totalBytes =
        state.downloads
            .filter { it.downloadStatus == DownloadStatus.DOWNLOADED }
            .sumOf { it.fileSizeBytes }

    AppScaffold(
        title = stringResource(R.string.downloads_title),
        onNavigateBack = onBack,
        actions = {
            if (state.downloads.isNotEmpty()) {
                TextButton(onClick = { onAction(PodcastAction.DeleteAllDownloads) }) {
                    Text(stringResource(R.string.downloads_clear_all))
                }
            }
        },
    ) { padding ->
        if (state.downloads.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.downloads_empty_title),
                message = stringResource(R.string.downloads_empty_message),
                icon = { IconDownload() },
                modifier = Modifier.padding(padding),
            )
        } else {
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text =
                            stringResource(
                                R.string.downloads_storage_summary,
                                downloadedCount,
                                PlaybackDomain.formatFileSize(totalBytes),
                            ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.downloads, key = { it.id }) { ep ->
                        val showTitle = state.showsById[ep.showId]?.title.orEmpty()
                        EpisodeRow(
                            episode = ep,
                            showTitle = showTitle,
                            onOpen = { onOpenEpisode(ep.id) },
                            onAction = onAction,
                        )
                    }
                }
            }
        }
    }
}
