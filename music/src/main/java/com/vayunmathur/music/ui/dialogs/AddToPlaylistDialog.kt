package com.vayunmathur.music.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AddToListDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Playlist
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
