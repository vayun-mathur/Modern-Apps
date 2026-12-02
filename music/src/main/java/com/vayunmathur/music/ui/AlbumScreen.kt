package com.vayunmathur.music.ui

import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.music.ui.components.ShufflePlayFab
import com.vayunmathur.music.platform.MusicViewModel
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Album

@Composable
fun AlbumsTabContent(backStack: NavBackStack<Route>, musicViewModel: MusicViewModel) {
    val albums by musicViewModel.albums.collectAsState()
    val loaded by musicViewModel.loaded.collectAsState()
    AlbumsContent(
        backStack = backStack,
        albums = albums,
        loaded = loaded,
        artistLabel = { album ->
            Text(album.artistString(musicViewModel), modifier = Modifier.sharedText("music-album-artist-${album.id}"))
        },
        fab = { ShufflePlayFab(musicViewModel) },
    )
}
