package com.vayunmathur.music.ui

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ListPage
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.platform.AlbumArt
import com.vayunmathur.library.ui.R as UiR

/** Stateless playlists tab: fixed [playlists] plus artwork URIs per playlist. */
@Composable
fun PlaylistsContent(
    backStack: NavBackStack<Route>,
    playlists: List<Playlist>,
    loaded: Boolean,
    emptyAction: @Composable () -> Unit,
    artUris: @Composable (Playlist) -> List<Uri>,
    fab: (@Composable () -> Unit)? = null,
) {
    if (playlists.isEmpty() && loaded) {
        EmptyState(
            title = stringResource(R.string.empty_playlists_title),
            message = stringResource(R.string.empty_playlists_message),
            action = emptyAction,
        )
        return
    }
    // Playlists come from Room via `SELECT * FROM Playlist`, which has no ORDER BY, so unlike the
    // MediaStore-backed tabs this one still sorts client-side. Hoisted because a Comparator built
    // at the call site is a new instance every recomposition, which invalidates memoised sorting.
    val byName = remember { compareBy<Playlist> { it.name } }
    if (isMediumWidth()) {
        MediaGridScaffold(
            items = playlists,
            searchString = { it.name },
            sortOrder = byName,
            fab = fab,
            isRefreshing = !loaded,
        ) { playlist ->
            PlaylistGridCard(
                playlist = playlist,
                artUris = artUris(playlist),
                onClick = { backStack.add(Route.PlaylistDetail(playlist.id)) },
            )
        }
        return
    }
    ListPage<Playlist, Route, Route.Song>(
        backStack,
        playlists,
        stringResource(UiR.string.search),
        {
            Text(
                it.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("music-playlist-name-${it.id}"),
            )
        },
        {},
        {
            Route.PlaylistDetail(it)
        },
        leadingContent = { playlist ->
            AlbumArt(
                artUris(playlist),
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .sharedContainer("music-playlist-art-${playlist.id}"),
            )
        },
        searchEnabled = true,
        fab = fab,
        searchString = { it.name },
        sortOrder = byName,
        isRefreshing = !loaded,
    )
}

@Composable
private fun PlaylistGridCard(
    playlist: Playlist,
    artUris: List<Uri>,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Spacing.sm)) {
            AlbumArt(
                artUris,
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .sharedContainer("music-playlist-art-${playlist.id}"),
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("music-playlist-name-${playlist.id}"),
            )
        }
    }
}
