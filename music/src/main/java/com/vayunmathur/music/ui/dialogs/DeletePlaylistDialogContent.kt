package com.vayunmathur.music.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.music.R

/** Stateless delete confirmation for the playlist named [name]. */
@Composable
fun DeletePlaylistDialogContent(
    name: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.dialog_delete_playlist),
        message = stringResource(R.string.dialog_delete_playlist_confirm, name),
        confirmLabel = stringResource(R.string.delete),
        dismissLabel = stringResource(R.string.cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = true,
    )
}
