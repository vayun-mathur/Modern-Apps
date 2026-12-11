package com.vayunmathur.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Album
import com.vayunmathur.music.data.Artist
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.platform.AlbumArt
import com.vayunmathur.music.platform.formatDuration
import com.vayunmathur.music.ui.components.AddToPlaylistButton
import com.vayunmathur.music.ui.components.PlayShuffleRow
import com.vayunmathur.music.ui.components.TrackListItem

/** Stateless artist detail: fixed [artist], [tracks] and [albums], actions as callbacks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistDetailContent(
    backStack: NavBackStack<Route>,
    artist: Artist,
    tracks: List<Music>,
    albums: List<Album>,
    totalDurationMs: Long,
    isPlaying: (Music) -> Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onAlbumClick: (Album) -> Unit,
    onTrackClick: (Music, Int) -> Unit,
    albumTracks: (Album) -> List<Music> = { album -> tracks.filter { it.albumId == album.id } },
    bottomBar: @Composable () -> Unit,
    onNavigateBack: () -> Unit,
) {
    DetailLazyColumn(
        title = {},
        onNavigateBack = onNavigateBack,
        bottomBar = bottomBar,
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val albumsUris = remember(albums) { albums.map { it.uri.toUri() } }

                AlbumArt(
                    albumsUris,
                    Modifier
                        .size(260.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .sharedContainer("music-artist-art-${artist.id}"),
                )

                Spacer(modifier = Modifier.height(24.dp))

                ListItem({
                    Text(
                        artist.name.ifBlank { stringResource(R.string.unknown_artist) },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }.sharedText("music-artist-name-${artist.id}"),
                    )
                }, Modifier, { Text(stringResource(R.string.label_artist)) }, {
                    Text(
                        stringResource(
                            R.string.artist_info_format,
                            pluralStringResource(R.plurals.num_songs_format, tracks.size, tracks.size),
                            formatDuration(totalDurationMs),
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                })
            }
        }

        item {
            PlayShuffleRow(onPlay = onPlay, onShuffle = onShuffle)
        }

        if (albums.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.label_albums),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
            }
        }

        itemsIndexed(albums) { _, album ->
            val albumMusic = remember(tracks, album.id) { albumTracks(album) }
            val albumDurationMs = remember(albumMusic) {
                albumMusic.sumOf { it.duration }
            }
            val albumYear = remember(albumMusic) {
                albumMusic.firstOrNull { it.year > 0 }?.year?.toString()
            }

            ListItem(
                content = {
                    Text(
                        album.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.sharedText("music-album-title-${album.id}"),
                    )
                },
                modifier = Modifier.clickable { onAlbumClick(album) },
                supportingContent = albumYear?.let { year ->
                    { Text(year, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                },
                trailingContent = { Text(formatDuration(albumDurationMs)) },
                leadingContent = {
                    AlbumArt(
                        album.uri.toUri(),
                        Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
                            .sharedContainer("music-album-art-${album.id}"),
                    )
                },
            )
        }

        if (tracks.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.label_songs),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
            }
        }

        itemsIndexed(tracks) { idx, music ->
            val playing = isPlaying(music)
            TrackListItem(
                title = music.title,
                isPlaying = playing,
                artUri = music.uri.toUri(),
                onClick = { onTrackClick(music, idx) },
                leading = if (playing) {
                    {
                        IconPlay(
                            modifier = Modifier.size(24.dp).padding(end = 8.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else null,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(formatDuration(music.duration))
                        AddToPlaylistButton(backStack, music)
                    }
                },
            )
        }
    }
}
