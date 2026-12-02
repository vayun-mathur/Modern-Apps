package com.vayunmathur.music.ui.components

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.Route

/** FAB that pushes the create-playlist dialog destination. */
@Composable
fun NewPlaylistFab(backStack: NavBackStack<Route>) {
    FloatingActionButton(onClick = { backStack.add(Route.CreatePlaylistDialog) }) {
        IconAdd()
    }
}
