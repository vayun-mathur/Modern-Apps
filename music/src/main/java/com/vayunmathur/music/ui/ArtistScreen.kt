package com.vayunmathur.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.Route
import com.vayunmathur.music.platform.MusicViewModel
import com.vayunmathur.music.ui.components.ShufflePlayFab

@Composable
fun ArtistsTabContent(backStack: NavBackStack<Route>, musicViewModel: MusicViewModel) {
    val artists by musicViewModel.artists.collectAsState()
    val loaded by musicViewModel.loaded.collectAsState()
    val allAlbums by musicViewModel.albums.collectAsState()
    ArtistsContent(
        backStack = backStack,
        artists = artists,
        loaded = loaded,
        artUris = { artist ->
            val albumIds by musicViewModel.matchedAlbumsForArtist(artist.id)
            val uris by remember(allAlbums, albumIds) {
                derivedStateOf { allAlbums.filter { it.id in albumIds }.map { it.uri.toUri() } }
            }
            uris
        },
        fab = { ShufflePlayFab(musicViewModel) },
    )
}
