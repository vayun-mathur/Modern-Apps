package com.vayunmathur.musichoarder.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.data.QueueTrackEntity
import com.vayunmathur.musichoarder.domain.DownloadState

/** Active download queue row displaying determinate progress, status, tag edit, retry, and cancel. */
@Composable
fun QueueTrackRow(
    track: QueueTrackEntity,
    onRetry: () -> Unit,
    onEditTags: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = track.downloadState
    val statusText =
        when (state) {
            DownloadState.QUEUED -> stringResource(R.string.status_queued)
            DownloadState.DOWNLOADING -> stringResource(R.string.status_downloading_pct, track.progressPercent)
            DownloadState.TAGGING -> stringResource(R.string.status_tagging)
            DownloadState.DONE -> stringResource(R.string.status_done)
            DownloadState.FAILED -> track.errorMessage.ifBlank { stringResource(R.string.status_failed) }
            DownloadState.PAUSED -> stringResource(R.string.status_paused)
        }
    val statusColor =
        if (state == DownloadState.FAILED) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrackArtwork(url = track.thumbnailUrl, size = 48.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOf(track.artist, track.audioFormat.name).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state == DownloadState.FAILED || state == DownloadState.PAUSED) {
                IconButton(onClick = onRetry) { IconRefresh() }
            }
            IconButton(onClick = onEditTags) { IconEdit() }
            IconButton(onClick = onRemove) { IconClose() }
        }
        if (state == DownloadState.DOWNLOADING || state == DownloadState.TAGGING) {
            LinearProgressIndicator(
                progress = { (track.progressPercent.coerceIn(0, 100)) / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
