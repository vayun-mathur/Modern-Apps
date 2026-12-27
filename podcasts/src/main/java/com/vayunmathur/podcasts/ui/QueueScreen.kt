package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconArrowDownward
import com.vayunmathur.library.ui.IconArrowUpward
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.QueueEntryUi
import com.vayunmathur.podcasts.ui.components.PodcastArtwork

/** Up Next playback queue with play-now, move up/down reordering, remove, and clear queue. */
@Composable
fun QueueScreen(
    entries: List<QueueEntryUi>,
    onAction: (PodcastAction) -> Unit,
) {
    val moveUpLabel = stringResource(R.string.a11y_move_up)
    val moveDownLabel = stringResource(R.string.a11y_move_down)
    AppScaffold(
        title = stringResource(R.string.queue_title),
        actions = {
            if (entries.isNotEmpty()) {
                TextButton(onClick = { onAction(PodcastAction.ClearQueue) }) {
                    Text(stringResource(R.string.queue_clear))
                }
            }
        },
    ) { padding ->
        if (entries.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.queue_empty_title),
                message = stringResource(R.string.queue_empty_message),
                icon = { IconList() },
                modifier = Modifier.padding(padding),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                itemsIndexed(entries, key = { _, e -> e.itemId }) { index, entry ->
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onAction(PodcastAction.PlayQueueEntry(entry)) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PodcastArtwork(
                                artworkUri = entry.artworkUri,
                                size = 48.dp,
                                isAudiobook = entry.isAudiobook,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sub =
                                    listOf(
                                        entry.subtitle,
                                        entry.durationMs
                                            .takeIf { it > 0L }
                                            ?.let(
                                                PlaybackDomain::formatDuration,
                                            ).orEmpty(),
                                    ).filter { it.isNotBlank() }.joinToString(" · ")
                                if (sub.isNotEmpty()) {
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onAction(PodcastAction.MoveQueueItem(index, index - 1)) },
                                enabled = index > 0,
                                modifier = Modifier.semantics { contentDescription = moveUpLabel },
                            ) {
                                IconArrowUpward()
                            }
                            IconButton(
                                onClick = { onAction(PodcastAction.MoveQueueItem(index, index + 1)) },
                                enabled = index < entries.lastIndex,
                                modifier = Modifier.semantics { contentDescription = moveDownLabel },
                            ) {
                                IconArrowDownward()
                            }
                            IconButton(onClick = { onAction(PodcastAction.RemoveFromQueue(entry.itemId)) }) {
                                IconClose()
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
