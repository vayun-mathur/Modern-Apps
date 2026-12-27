package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.domain.ChaptersParser
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.ui.components.PodcastArtwork

/** Navigation callbacks for [EpisodeDetailScreen]. */
data class EpisodeDetailNav(
    val onOpenChapters: (String) -> Unit,
    val onOpenBookmarks: (String) -> Unit,
    val onBack: () -> Unit,
)

/** Episode detail screen showing artwork, playback/download/queue controls, chapters, and show notes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EpisodeDetailScreen(
    episode: PodcastEpisode?,
    show: PodcastShow?,
    onAction: (PodcastAction) -> Unit,
    nav: EpisodeDetailNav,
) {
    DetailScaffold(
        title = show?.title ?: stringResource(R.string.tab_latest),
        onNavigateBack = nav.onBack,
    ) {
        if (episode == null) {
            EmptyState(title = stringResource(R.string.episode_not_found), icon = { IconMic() })
        } else {
            val chapters = ChaptersParser.decodeChapters(episode.chaptersJson)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PodcastArtwork(artworkUri = episode.artworkUrl ?: show?.artworkUrl, size = 84.dp, cornerRadius = 14.dp)
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = episode.title, style = MaterialTheme.typography.titleLarge)
                    if (episode.durationMs > 0L) {
                        Text(
                            text = PlaybackDomain.formatDuration(episode.durationMs),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { onAction(PodcastAction.PlayEpisode(episode)) }) {
                    Text(stringResource(if (episode.positionMs > 0L) R.string.resume else R.string.play))
                }
                FilledTonalButton(onClick = { onAction(PodcastAction.EnqueueEpisode(episode.id, playNext = true)) }) {
                    Text(stringResource(R.string.play_next))
                }
                if (episode.downloadStatus == DownloadStatus.DOWNLOADED) {
                    OutlinedButton(onClick = { onAction(PodcastAction.DeleteDownload(episode.id)) }) {
                        Text(stringResource(R.string.delete_download))
                    }
                } else {
                    OutlinedButton(onClick = { onAction(PodcastAction.DownloadEpisode(episode.id)) }) {
                        Text(stringResource(R.string.download))
                    }
                }
                OutlinedButton(onClick = { onAction(PodcastAction.SetEpisodePlayed(episode.id, !episode.played)) }) {
                    Text(stringResource(if (episode.played) R.string.mark_unplayed else R.string.mark_played))
                }
                if (chapters.isNotEmpty()) {
                    OutlinedButton(onClick = { nav.onOpenChapters(episode.id) }) {
                        Text(stringResource(R.string.player_chapters))
                    }
                }
                OutlinedButton(onClick = { nav.onOpenBookmarks(episode.id) }) {
                    Text(stringResource(R.string.player_bookmarks))
                }
            }
            if (episode.description.isNotBlank()) {
                DetailSection(title = stringResource(R.string.episode_show_notes)) {
                    Text(
                        text = episode.description,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
