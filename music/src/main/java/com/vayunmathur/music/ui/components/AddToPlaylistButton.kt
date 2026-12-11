package com.vayunmathur.music.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Music

@Composable
fun AddToPlaylistButton(
    backStack: NavBackStack<Route>,
    music: Music,
) {
    val description = stringResource(R.string.dialog_add_to_playlist)
    IconButton(
        onClick = { backStack.add(Route.AddToPlaylistDialog(music.id)) },
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        IconMoreVert()
    }
}
