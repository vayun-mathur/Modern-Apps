package com.vayunmathur.music.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AddToListDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.music.R
import com.vayunmathur.music.data.Playlist

/** Stateless add-to-playlist picker over fixed [playlists]. */
@Composable
fun AddToPlaylistDialogContent(
    playlists: List<Playlist>,
    onCreate: (String) -> Unit,
    onConfirm: (Set<Playlist>) -> Unit,
    onDismiss: () -> Unit,
) {
    AddToListDialog(
        title = stringResource(R.string.dialog_add_to_playlist),
        options = playlists,
        itemLabel = { it.name },
        confirmLabel = stringResource(UiR.string.ok),
        dismissLabel = stringResource(UiR.string.cancel),
        itemKey = { it.id },
        createLabel = stringResource(R.string.new_playlist),
        canCreate = { name -> name.isNotBlank() && playlists.none { it.name == name.trim() } },
        onCreate = onCreate,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
