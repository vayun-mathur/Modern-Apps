package com.vayunmathur.music.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.R
import com.vayunmathur.music.Route

/** FAB that pushes the create-playlist dialog destination. */
@Composable
fun NewPlaylistFab(backStack: NavBackStack<Route>) {
    val description = stringResource(R.string.new_playlist)
    FloatingActionButton(
        onClick = { backStack.add(Route.CreatePlaylistDialog) },
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        IconAdd()
    }
}
