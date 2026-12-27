package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.ui.components.EpisodeRow
import com.vayunmathur.podcasts.ui.components.PodcastArtwork

/** Show detail screen displaying artwork, description, subscribe toggle, and episode list. */
@Composable
fun ShowDetailScreen(
    show: PodcastShow?,
    episodes: List<PodcastEpisode>,
    onAction: (PodcastAction) -> Unit,
    onOpenEpisode: (String) -> Unit,
    onBack: () -> Unit,
) {
    DetailLazyColumn(
        title = show?.title ?: stringResource(R.string.tab_shows),
        onNavigateBack = onBack,
        actions = {
            if (show != null) {
                IconButton(onClick = { onAction(PodcastAction.Refresh) }) {
                    IconRefresh()
                }
            }
        },
    ) {
        if (show == null) {
            item {
                EmptyState(title = stringResource(R.string.show_not_found), icon = { IconMic() })
            }
        } else {
            item(key = "show_header") {
                ShowHeaderBlock(show = show, onAction = onAction)
            }
            item(key = "episodes_heading") {
                Text(
                    text = stringResource(R.string.show_episodes_heading),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (episodes.isEmpty()) {
                item(key = "episodes_empty") {
                    Text(
                        text = stringResource(R.string.show_no_episodes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(episodes, key = { it.id }) { ep ->
                    EpisodeRow(
                        episode = ep,
                        showTitle = show.title,
                        onOpen = { onOpenEpisode(ep.id) },
                        onAction = onAction,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShowHeaderBlock(
    show: PodcastShow,
    onAction: (PodcastAction) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PodcastArtwork(artworkUri = show.artworkUrl, size = 88.dp, cornerRadius = 14.dp)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = show.title, style = MaterialTheme.typography.titleLarge)
                if (show.author.isNotBlank()) {
                    Text(
                        text = show.author,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (show.categories.isNotBlank()) {
                    Text(
                        text = show.categories,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
        if (show.subscribed) {
            OutlinedButton(onClick = { onAction(PodcastAction.SetSubscribed(show.id, false)) }) {
                Text(stringResource(R.string.unsubscribe))
            }
        } else {
            FilledTonalButton(onClick = { onAction(PodcastAction.SetSubscribed(show.id, true)) }) {
                Text(stringResource(R.string.subscribe))
            }
        }
        if (show.description.isNotBlank()) {
            Text(
                text = show.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
