package com.vayunmathur.musichoarder.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.domain.CollectionKind
import com.vayunmathur.musichoarder.domain.LibraryPathPlanner
import com.vayunmathur.musichoarder.domain.MusicCollection
import com.vayunmathur.musichoarder.domain.MusicTrack
import com.vayunmathur.musichoarder.platform.HoarderAction
import com.vayunmathur.musichoarder.ui.components.TrackArtwork

/** Album, Playlist, or Artist detail screen featuring one-tap "Download all" and pagination. */
@Composable
fun CollectionDetailScreen(
    collection: MusicCollection?,
    fallbackTitle: String,
    isLoading: Boolean,
    errorMessage: String?,
    onAction: (HoarderAction) -> Unit,
    onBack: () -> Unit,
) {
    val title = collection?.title?.ifBlank { fallbackTitle } ?: fallbackTitle
    val tracks = collection?.tracks.orEmpty()

    AppScaffold(
        title = title,
        onNavigateBack = onBack,
        isRefreshing = isLoading,
        refreshEnabled = false,
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            if (collection != null && tracks.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    item(key = "header") {
                        CollectionHeader(
                            collection = collection,
                            onDownloadAll = {
                                onAction(HoarderAction.DownloadAll(collection.tracks, collection.title))
                            },
                        )
                    }
                    itemsIndexed(tracks, key = { idx, t -> "${idx}_${t.videoId}" }) { idx, track ->
                        CollectionTrackRow(
                            index = idx + 1,
                            track = track,
                            onDownload = { onAction(HoarderAction.DownloadTrack(track)) },
                        )
                    }
                    if (!collection.continuationToken.isNullOrBlank()) {
                        item(key = "load_more") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                FilledTonalButton(
                                    onClick = { onAction(HoarderAction.LoadMoreCollectionTracks) },
                                    enabled = !isLoading,
                                ) {
                                    Text(stringResource(R.string.load_more_tracks))
                                }
                            }
                        }
                    }
                }
            } else if (!isLoading) {
                EmptyState(
                    title = stringResource(R.string.collection_empty),
                    icon = { IconMusicNote() },
                )
            }
        }
    }
}

@Composable
private fun CollectionHeader(
    collection: MusicCollection,
    onDownloadAll: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtwork(
            url = collection.thumbnailUrl,
            size = 96.dp,
            cornerRadius = 14.dp,
            isAlbum = collection.kind == CollectionKind.ALBUM,
            isArtist = collection.kind == CollectionKind.ARTIST,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = collection.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (collection.subtitle.isNotBlank()) {
                Text(
                    text = collection.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(onClick = onDownloadAll) {
                Text(stringResource(R.string.download_all_tracks_count, collection.tracks.size))
            }
        }
    }
}

@Composable
private fun CollectionTrackRow(
    index: Int,
    track: MusicTrack,
    onDownload: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onDownload)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = index.toString().padStart(2, '0'),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val dur = LibraryPathPlanner.formatDuration(track.durationSeconds)
            val sub = listOf(track.artist, dur).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onDownload) { IconDownload() }
    }
}
