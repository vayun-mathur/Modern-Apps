package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ListPage
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ProvideTextStyle
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Album
import com.vayunmathur.music.platform.AlbumArt
import com.vayunmathur.library.ui.R as UiR

/** Stateless albums tab: fixed [albums] plus an [artistLabel] per album. */
@Composable
fun AlbumsContent(
    backStack: NavBackStack<Route>,
    albums: List<Album>,
    loaded: Boolean,
    artistLabel: @Composable (Album) -> Unit,
    fab: (@Composable () -> Unit)? = null,
) {
    if (albums.isEmpty() && loaded) {
        EmptyState(
            title = stringResource(R.string.empty_albums_title),
            message = stringResource(R.string.empty_albums_message),
        )
        return
    }
    if (isMediumWidth()) {
        MediaGridScaffold(
            items = albums,
            searchString = { it.name },
            fab = fab,
            isRefreshing = !loaded,
        ) { album ->
            AlbumGridCard(
                album = album,
                artistLabel = artistLabel,
                onClick = { backStack.add(Route.AlbumDetail(album.id)) },
            )
        }
        return
    }
    ListPage<Album, Route, Route.Song>(
        backStack,
        albums,
        stringResource(UiR.string.search),
        {
            Text(
                it.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("music-album-title-${it.id}"),
            )
        },
        {
            artistLabel(it)
        },
        {
            Route.AlbumDetail(it)
        },
        leadingContent = { album ->
            AlbumArt(
                album.uri.toUri(),
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .sharedContainer("music-album-art-${album.id}"),
            )
        },
        searchEnabled = true,
        fab = fab,
        searchString = { it.name },
        isRefreshing = !loaded,
        // getAlbums already returns them sorted by name.
    )
}

@Composable
private fun AlbumGridCard(
    album: Album,
    artistLabel: @Composable (Album) -> Unit,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Spacing.sm)) {
            AlbumArt(
                album.uri.toUri(),
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .sharedContainer("music-album-art-${album.id}"),
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = album.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("music-album-title-${album.id}"),
            )
            ProvideTextStyle(
                MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            ) {
                artistLabel(album)
            }
        }
    }
}
