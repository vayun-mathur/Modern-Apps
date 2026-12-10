package com.vayunmathur.music.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.Route
import com.vayunmathur.music.platform.MusicViewModel

@Composable
fun AddToPlaylistDialog(backStack: NavBackStack<Route>, musicViewModel: MusicViewModel, musicId: Long) {
    val playlists by musicViewModel.playlists.collectAsState()

    AddToPlaylistDialogContent(
        playlists = playlists,
        onCreate = { name -> musicViewModel.createPlaylist(name.trim()) {} },
        onConfirm = { selected ->
            selected.forEach { musicViewModel.addMusicToPlaylist(it.id, musicId) {} }
            backStack.pop()
        },
        onDismiss = { backStack.pop() },
    )
}
