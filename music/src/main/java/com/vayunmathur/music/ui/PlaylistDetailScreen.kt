package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.Route
import com.vayunmathur.music.platform.MusicViewModel
import com.vayunmathur.music.platform.playlistSongsInOrder
import com.vayunmathur.music.ui.components.PlayingBottomBar

/** Binds [PlaylistDetailContent] to the ViewModel. */
@Composable
fun PlaylistDetailScreen(backStack: NavBackStack<Route>, musicViewModel: MusicViewModel, playlistId: Long) {
    val playlist by musicViewModel.playlistState(playlistId)
    val current = playlist ?: return

    val allMusic by musicViewModel.music.collectAsState()
    val matchedIds by musicViewModel.matchedMusicForPlaylist(playlistId)
    val musicInPlaylist = remember(allMusic, matchedIds) {
        playlistSongsInOrder(allMusic, matchedIds)
    }

    val currentMediaItem by musicViewModel.currentMediaItem.collectAsState()
    val currentSource by musicViewModel.currentSource.collectAsState()

    PlaylistDetailContent(
        playlist = current,
        tracks = musicInPlaylist,
        isPlaying = { music ->
            currentMediaItem?.mediaId == music.id.toString() && currentSource == "playlist_$playlistId"
        },
        onDeleteRequest = { backStack.add(Route.DeletePlaylistDialog(playlistId, current.name)) },
        onRenameRequest = { backStack.add(Route.RenamePlaylistDialog(playlistId, current.name)) },
        onPlay = {
            musicViewModel.playSong(musicInPlaylist, 0, sourceId = "playlist_$playlistId", sourceName = current.name)
        },
        onShuffle = {
            musicViewModel.playShuffled(musicInPlaylist, sourceId = "playlist_$playlistId", sourceName = current.name)
        },
        onTrackClick = { _, idx ->
            musicViewModel.playSong(musicInPlaylist, idx, sourceId = "playlist_$playlistId", sourceName = current.name)
        },
        onRemoveTrack = { music -> musicViewModel.removeMusicFromPlaylist(playlistId, music.id) },
        bottomBar = { PlayingBottomBar(musicViewModel, backStack, Modifier.navigationBarsPadding()) },
        onNavigateBack = { backStack.pop() },
    )
}
