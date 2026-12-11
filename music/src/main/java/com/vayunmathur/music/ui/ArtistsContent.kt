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
import com.vayunmathur.music.data.Artist
import com.vayunmathur.music.platform.AlbumArt
import com.vayunmathur.library.ui.R as UiR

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
        EmptyState(
            title = stringResource(R.string.empty_artists_title),
            message = stringResource(R.string.empty_artists_message),
        )
        return
    }
    if (isMediumWidth()) {
        MediaGridScaffold(
            items = artists,
            searchString = { it.name },
            fab = fab,
            isRefreshing = !loaded,
        ) { artist ->
            ArtistGridCard(
                artist = artist,
                artUris = artUris(artist),
                onClick = { backStack.add(Route.ArtistDetail(artist.id)) },
            )
        }
        return
    }
    ListPage<Artist, Route, Route.Song>(
        backStack,
        artists,
        stringResource(UiR.string.search),
        {
            Text(
                it.name.ifBlank { stringResource(R.string.unknown_artist) },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("music-artist-name-${it.id}"),
            )
        },
        {},
        {
            Route.ArtistDetail(it)
        },
        leadingContent = { artist ->
            AlbumArt(
                artUris(artist),
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .sharedContainer("music-artist-art-${artist.id}"),
            )
        },
        searchEnabled = true,
        fab = fab,
        searchString = { it.name },
        isRefreshing = !loaded,
        // getArtists already returns them sorted by name.
    )
}

@Composable
private fun ArtistGridCard(
    artist: Artist,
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
                    .sharedContainer("music-artist-art-${artist.id}"),
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = artist.name.ifBlank { stringResource(R.string.unknown_artist) },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("music-artist-name-${artist.id}"),
            )
        }
    }
}
