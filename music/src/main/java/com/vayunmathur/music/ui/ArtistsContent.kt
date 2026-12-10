package com.vayunmathur.music.ui

import android.net.Uri
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ListPage
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Artist
import com.vayunmathur.music.platform.AlbumArt

/** Stateless artists tab: fixed [artists] plus artwork URIs per artist. */
@Composable
fun ArtistsContent(
    backStack: NavBackStack<Route>,
    artists: List<Artist>,
    loaded: Boolean,
    artUris: @Composable (Artist) -> List<Uri>,
    fab: (@Composable () -> Unit)? = null,
) {
    if (artists.isEmpty() && loaded) {
        EmptyState(title = stringResource(R.string.empty_artists_title), message = stringResource(R.string.empty_artists_message))
        return
    }
    ListPage<Artist, Route, Route.Song>(backStack, artists, stringResource(UiR.string.search), {
        Text(
            it.name.ifBlank { stringResource(R.string.unknown_artist) },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.sharedText("music-artist-name-${it.id}"),
        )
    }, {
    }, {
        Route.ArtistDetail(it)
    }, leadingContent = { artist ->
        AlbumArt(artUris(artist), Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).sharedContainer("music-artist-art-${artist.id}"))
    }, searchEnabled = true, fab = fab, searchString = { it.name }, isRefreshing = !loaded,
    // getArtists already returns them sorted by name.
    )
}
