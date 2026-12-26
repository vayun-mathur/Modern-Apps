package com.vayunmathur.music.ui

import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.platform.MusicViewModel
import com.vayunmathur.music.ui.dialogs.AddToPlaylistDialog
import com.vayunmathur.music.ui.dialogs.CreatePlaylistDialog
import com.vayunmathur.music.ui.dialogs.DeletePlaylistDialogContent
import com.vayunmathur.music.ui.dialogs.RenamePlaylistDialogContent

/** Registers the four main library tab destinations plus startup loading. */
internal fun EntryProviderScope<Route>.registerMusicTabEntries(
    backStack: NavBackStack<Route>,
    musicViewModel: MusicViewModel,
) {
    entry<Route.Loading>(metadata = LoadingPage()) {
        MusicTabsScreen(backStack, musicViewModel, Route.Loading)
    }
    entry<Route.Home>(metadata = ListPage() + SiblingPage()) {
        MusicTabsScreen(backStack, musicViewModel, Route.Home)
    }
    entry<Route.Albums>(metadata = ListPage() + SiblingPage()) {
        MusicTabsScreen(backStack, musicViewModel, Route.Albums)
    }
    entry<Route.Artists>(metadata = ListPage() + SiblingPage()) {
        MusicTabsScreen(backStack, musicViewModel, Route.Artists)
    }
    entry<Route.Playlists>(metadata = ListPage() + SiblingPage()) {
        MusicTabsScreen(backStack, musicViewModel, Route.Playlists)
    }
}

/** Registers the now-playing and album/artist/playlist detail destinations. */
internal fun EntryProviderScope<Route>.registerMusicDetailEntries(
    backStack: NavBackStack<Route>,
    musicViewModel: MusicViewModel,
) {
    entry<Route.Song>(metadata = MorphPage()) {
        SongScreen(backStack, musicViewModel)
    }
    entry<Route.AlbumDetail>(metadata = ListDetailPage() + MorphPage()) {
        AlbumDetailScreen(backStack, musicViewModel, it.albumId)
    }
    entry<Route.ArtistDetail>(metadata = ListDetailPage() + MorphPage()) {
        ArtistDetailScreen(backStack, musicViewModel, it.artistId)
    }
    entry<Route.PlaylistDetail>(metadata = ListDetailPage() + MorphPage()) {
        PlaylistDetailScreen(backStack, musicViewModel, it.playlistId)
    }
}

/** Registers the playlist CRUD and add-to-playlist dialog destinations. */
internal fun EntryProviderScope<Route>.registerMusicDialogEntries(
    backStack: NavBackStack<Route>,
    musicViewModel: MusicViewModel,
) {
    entry<Route.AddToPlaylistDialog>(metadata = DialogPage()) {
        AddToPlaylistDialog(backStack, musicViewModel, it.musicId)
    }
    entry<Route.CreatePlaylistDialog>(metadata = DialogPage()) {
        CreatePlaylistDialog(
            onDismiss = { backStack.pop() },
            onCreate = { name ->
                backStack.pop()
                musicViewModel.createPlaylist(name)
            },
        )
    }
    entry<Route.DeletePlaylistDialog>(metadata = DialogPage()) { route ->
        DeletePlaylistDialogContent(
            name = route.name,
            onConfirm = {
                // ConfirmDialog invokes onDismiss() before onConfirm(), which already
                // popped Route.DeletePlaylistDialog; only pop the deleted detail route
                // (never the root tab).
                val toDelete = Playlist(route.playlistId, route.name)
                if (
                    backStack.backStack.size > 1 &&
                    backStack.backStack.lastOrNull() == Route.PlaylistDetail(route.playlistId)
                ) {
                    backStack.pop()
                }
                musicViewModel.deletePlaylist(toDelete)
            },
            onDismiss = {
                if (
                    backStack.backStack.size > 1 &&
                    backStack.backStack.lastOrNull() is Route.DeletePlaylistDialog
                ) {
                    backStack.pop()
                }
            },
        )
    }
    entry<Route.RenamePlaylistDialog>(metadata = DialogPage()) { route ->
        RenamePlaylistDialogContent(
            initialName = route.name,
            onConfirm = { newName ->
                backStack.pop()
                musicViewModel.renamePlaylist(Playlist(route.playlistId, route.name), newName)
            },
            onDismiss = { backStack.pop() },
        )
    }
}
