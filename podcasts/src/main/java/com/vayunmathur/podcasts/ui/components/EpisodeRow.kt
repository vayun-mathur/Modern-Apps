package com.vayunmathur.podcasts.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheckCircle
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconPlayCircle
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.platform.PodcastAction

/** Reusable podcast episode row with artwork, progress/download status, play button, and overflow actions. */
@Composable
fun EpisodeRow(
    episode: PodcastEpisode,
    showTitle: String,
    onOpen: () -> Unit,
    onAction: (PodcastAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val metaLine = buildEpisodeMetaLine(episode, showTitle)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PodcastArtwork(artworkUri = episode.artworkUrl, size = 56.dp)
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = episode.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metaLine.isNotEmpty()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                EpisodeStatusLine(episode)
            }
            IconButton(onClick = { onAction(PodcastAction.PlayEpisode(episode)) }) {
                IconPlayCircle(tint = MaterialTheme.colorScheme.primary)
            }
            OverflowMenu(icon = { IconMoreVert() }) {
                Item(
                    text = stringResource(R.string.play_next),
                    leadingIcon = { IconList() },
                    onClick = { onAction(PodcastAction.EnqueueEpisode(episode.id, playNext = true)) },
                )
                Item(
                    text = stringResource(R.string.add_to_queue),
                    leadingIcon = { IconList() },
                    onClick = { onAction(PodcastAction.EnqueueEpisode(episode.id, playNext = false)) },
                )
                if (episode.downloadStatus == DownloadStatus.DOWNLOADED) {
                    Item(
                        text = stringResource(R.string.delete_download),
                        leadingIcon = { IconDelete() },
                        onClick = { onAction(PodcastAction.DeleteDownload(episode.id)) },
                    )
                } else {
                    Item(
                        text = stringResource(R.string.download),
                        leadingIcon = { IconDownload() },
                        onClick = { onAction(PodcastAction.DownloadEpisode(episode.id)) },
                    )
                }
                Item(
                    text = stringResource(if (episode.played) R.string.mark_unplayed else R.string.mark_played),
                    leadingIcon = { IconCheckCircle() },
                    onClick = { onAction(PodcastAction.SetEpisodePlayed(episode.id, !episode.played)) },
                )
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun EpisodeStatusLine(episode: PodcastEpisode) {
    when {
        episode.downloadStatus == DownloadStatus.DOWNLOADING -> {
            Text(
                text = stringResource(R.string.downloading_percent, episode.downloadProgress),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            LinearProgressIndicator(
                progress = { (episode.downloadProgress / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        episode.downloadStatus == DownloadStatus.FAILED -> {
            Text(
                text = stringResource(R.string.download_failed),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        episode.played -> {
            Text(
                text = stringResource(R.string.played_badge),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        episode.positionMs > 0L && episode.durationMs > 0L -> {
            val remaining = (episode.durationMs - episode.positionMs).coerceAtLeast(0L)
            Text(
                text = stringResource(R.string.remaining_time, PlaybackDomain.formatDuration(remaining)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            LinearProgressIndicator(
                progress = { (episode.positionMs.toFloat() / episode.durationMs.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        episode.downloadStatus == DownloadStatus.DOWNLOADED -> {
            val label =
                if (episode.fileSizeBytes > 0L) {
                    "${stringResource(R.string.downloaded)} · ${PlaybackDomain.formatFileSize(episode.fileSizeBytes)}"
                } else {
                    stringResource(R.string.downloaded)
                }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
}

@Composable
private fun buildEpisodeMetaLine(
    episode: PodcastEpisode,
    showTitle: String,
): String {
    val parts = ArrayList<String>(4)
    if (showTitle.isNotBlank()) parts += showTitle
    val epNum = episode.episodeNumber
    val seasonNum = episode.seasonNumber
    if (seasonNum != null && epNum != null) {
        parts += stringResource(R.string.season_episode_label, seasonNum, epNum)
    } else if (epNum != null) {
        parts += stringResource(R.string.episode_number_label, epNum)
    }
    if (episode.durationMs > 0L) {
        parts += PlaybackDomain.formatDuration(episode.durationMs)
    }
    return parts.joinToString(" · ")
}
