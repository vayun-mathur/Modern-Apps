package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.Route
import com.vayunmathur.music.platform.MusicViewModel
import com.vayunmathur.music.ui.components.PlayingBottomBar

/** Binds [ArtistDetailContent] to the ViewModel. */
@Composable
fun ArtistDetailScreen(backStack: NavBackStack<Route>, musicViewModel: MusicViewModel, artistId: Long) {
    val artistValue by musicViewModel.artistState(artistId)
    val artist = artistValue ?: return
    val allMusic by musicViewModel.music.collectAsState()
    val artistsMusic = remember(allMusic, artistId) {
        allMusic.filter { it.artistId == artistId }
    }
    val artistTotalDurationMs = remember(artistsMusic) {
        artistsMusic.sumOf { it.duration }
    }
    val albumIds by musicViewModel.matchedAlbumsForArtist(artistId)
    val allAlbums by musicViewModel.albums.collectAsState()
    val albums by remember { derivedStateOf {
        albumIds.mapNotNull { id -> allAlbums.find { it.id == id } }
    } }

    val currentMediaItem by musicViewModel.currentMediaItem.collectAsState()
    val currentSource by musicViewModel.currentSource.collectAsState()

    ArtistDetailContent(
        backStack = backStack,
        artist = artist,
        tracks = artistsMusic,
        albums = albums,
        totalDurationMs = artistTotalDurationMs,
        isPlaying = { music ->
            currentMediaItem?.mediaId == music.id.toString() && currentSource == "artist_$artistId"
        },
        onPlay = {
            musicViewModel.playSong(artistsMusic, 0, sourceId = "artist_$artistId", sourceName = artist.name)
        },
        onShuffle = {
            musicViewModel.playShuffled(artistsMusic, sourceId = "artist_$artistId", sourceName = artist.name)
        },
        onAlbumClick = { album ->
            // Another album off the same artist replaces the detail instead of
            // stacking AlbumDetail on AlbumDetail.
            backStack.pushOrReplace(Route.AlbumDetail(album.id))
        },
        onTrackClick = { _, idx ->
            musicViewModel.playSong(artistsMusic, idx, sourceId = "artist_$artistId", sourceName = artist.name)
        },
        albumTracks = { album -> allMusic.filter { it.albumId == album.id } },
        bottomBar = { PlayingBottomBar(musicViewModel, backStack, Modifier.navigationBarsPadding()) },
        onNavigateBack = { backStack.pop() },
    )
}
