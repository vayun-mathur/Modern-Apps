package com.vayunmathur.musichoarder.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.musichoarder.domain.CollectionKind
import com.vayunmathur.musichoarder.domain.LibraryPathPlanner
import com.vayunmathur.musichoarder.domain.MusicTrack
import com.vayunmathur.musichoarder.domain.SearchResultItem

/** One search result row for a Song (direct download), Album, Playlist, or Artist. */
@Composable
fun SearchResultRow(
    item: SearchResultItem,
    onDownloadTrack: (MusicTrack) -> Unit,
    onOpenCollection: (browseId: String, title: String, kind: CollectionKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val onRowClick: () -> Unit = {
        when (item) {
            is SearchResultItem.Song -> onDownloadTrack(item.track)
            is SearchResultItem.Album -> onOpenCollection(item.browseId, item.title, CollectionKind.ALBUM)
            is SearchResultItem.Playlist -> onOpenCollection(item.browseId, item.title, CollectionKind.PLAYLIST)
            is SearchResultItem.Artist -> onOpenCollection(item.browseId, item.title, CollectionKind.ARTIST)
        }
    }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClick = onRowClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtwork(
            url = item.thumbnailUrl,
            isAlbum = item is SearchResultItem.Album,
            isArtist = item is SearchResultItem.Artist,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val secondary = buildSecondaryLine(item)
            if (secondary.isNotBlank()) {
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when (item) {
            is SearchResultItem.Song ->
                IconButton(onClick = { onDownloadTrack(item.track) }) {
                    IconDownload()
                }
            else -> IconChevronRight(tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun buildSecondaryLine(item: SearchResultItem): String =
    when (item) {
        is SearchResultItem.Song -> {
            val dur = LibraryPathPlanner.formatDuration(item.track.durationSeconds)
            listOf(item.subtitle, dur).filter { it.isNotBlank() }.joinToString(" · ")
        }
        else -> item.subtitle
    }
