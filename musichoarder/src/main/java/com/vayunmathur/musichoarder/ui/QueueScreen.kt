package com.vayunmathur.musichoarder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.data.QueueTrackEntity
import com.vayunmathur.musichoarder.domain.DownloadState
import com.vayunmathur.musichoarder.platform.HoarderAction
import com.vayunmathur.musichoarder.ui.components.QueueTrackRow

/** Live concurrent download queue tab with Pause All, Resume All, and Retry Failed controls. */
@Composable
fun QueueScreen(
    tracks: List<QueueTrackEntity>,
    onAction: (HoarderAction) -> Unit,
    onEditTags: (videoId: String) -> Unit,
) {
    val activeCount =
        tracks.count {
            it.downloadState == DownloadState.DOWNLOADING || it.downloadState == DownloadState.TAGGING
        }
    val queuedCount = tracks.count { it.downloadState == DownloadState.QUEUED }
    val hasPaused = tracks.any { it.downloadState == DownloadState.PAUSED }
    val hasFailed = tracks.any { it.downloadState == DownloadState.FAILED }
    val hasRunningOrQueued = activeCount > 0 || queuedCount > 0

    AppScaffold(
        title = stringResource(R.string.tab_queue),
        actions = {
            if (hasRunningOrQueued) {
                IconButton(onClick = { onAction(HoarderAction.PauseAll) }) { IconPause() }
            }
            if (hasPaused) {
                IconButton(onClick = { onAction(HoarderAction.ResumeAll) }) { IconPlay() }
            }
            if (hasFailed) {
                IconButton(onClick = { onAction(HoarderAction.RetryFailed) }) { IconRefresh() }
            }
        },
    ) { padding ->
        if (tracks.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.queue_empty_title),
                message = stringResource(R.string.queue_empty_message),
                icon = { IconDownload() },
                modifier = Modifier.padding(padding),
            )
        } else {
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                QueueActionHeader(
                    activeCount = activeCount,
                    queuedCount = queuedCount,
                    hasRunningOrQueued = hasRunningOrQueued,
                    hasPaused = hasPaused,
                    hasFailed = hasFailed,
                    onAction = onAction,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(tracks, key = { it.videoId }) { track ->
                        QueueTrackRow(
                            track = track,
                            onRetry = { onAction(HoarderAction.RetrySingleTrack(track.videoId)) },
                            onEditTags = { onEditTags(track.videoId) },
                            onRemove = { onAction(HoarderAction.RemoveTrack(track.videoId)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueActionHeader(
    activeCount: Int,
    queuedCount: Int,
    hasRunningOrQueued: Boolean,
    hasPaused: Boolean,
    hasFailed: Boolean,
    onAction: (HoarderAction) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.queue_summary_counts, activeCount, queuedCount),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasRunningOrQueued) {
                FilledTonalButton(onClick = { onAction(HoarderAction.PauseAll) }) {
                    Text(stringResource(R.string.pause_all))
                }
            }
            if (hasPaused) {
                FilledTonalButton(onClick = { onAction(HoarderAction.ResumeAll) }) {
                    Text(stringResource(R.string.resume_all))
                }
            }
            if (hasFailed) {
                FilledTonalButton(onClick = { onAction(HoarderAction.RetryFailed) }) {
                    Text(stringResource(R.string.retry_failed))
                }
            }
        }
    }
}
