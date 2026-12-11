package com.vayunmathur.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconLibraryMusic
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.music.R
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.platform.AlbumArt
import com.vayunmathur.music.ui.components.PlayShuffleRow
import com.vayunmathur.music.ui.components.TrackListItem

/** Stateless playlist detail: fixed [playlist] and [tracks], actions as callbacks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailContent(
    playlist: Playlist,
    tracks: List<Music>,
    isPlaying: (Music) -> Boolean,
    onDeleteRequest: () -> Unit,
    onRenameRequest: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onTrackClick: (Music, Int) -> Unit,
    onRemoveTrack: (Music) -> Unit,
    bottomBar: @Composable () -> Unit,
    onNavigateBack: () -> Unit,
) {
    val deletePlaylistDesc = stringResource(R.string.dialog_delete_playlist)
    val renamePlaylistLabel = stringResource(R.string.dialog_rename_playlist)
    val removeTrackDesc = stringResource(R.string.a11y_remove_from_playlist)

    DetailLazyColumn(
        title = {},
        onNavigateBack = onNavigateBack,
        actions = {
            IconButton(
                onClick = onDeleteRequest,
                modifier = Modifier.semantics { contentDescription = deletePlaylistDesc },
            ) {
                IconDelete()
            }
        },
        bottomBar = bottomBar,
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(260.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .sharedContainer("music-playlist-art-${playlist.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (tracks.isEmpty()) {
                        IconLibraryMusic(Modifier.size(100.dp))
                    } else {
                        AlbumArt(tracks.map { it.uri.toUri() }, Modifier.fillMaxSize())
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                ListItem({
                    Text(
                        playlist.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .semantics { heading() }
                            .clickable(role = Role.Button, onClickLabel = renamePlaylistLabel) { onRenameRequest() }
                            .sharedText("music-playlist-name-${playlist.id}"),
                    )
                }, Modifier, { Text(stringResource(R.string.label_playlist)) }, {
                    Text(pluralStringResource(R.plurals.num_songs_format, tracks.size, tracks.size))
                })
            }
        }

        item {
            PlayShuffleRow(onPlay = onPlay, onShuffle = onShuffle)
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
                    IconButton(
                        onClick = { onRemoveTrack(music) },
                        modifier = Modifier.semantics { contentDescription = removeTrackDesc },
                    ) {
                        IconClose()
                    }
                },
            )
        }
    }
}
