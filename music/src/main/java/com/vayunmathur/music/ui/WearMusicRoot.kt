package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.music.sync.WearLinkBridge
import com.vayunmathur.library.ui.IconMobileArrowRight

/** Root switch over [WearRoute]: every phone page has exactly one watch screen here. */
@Composable
fun WearMusicRoot(store: WearMusicStore, route: WearRoute, onRoute: (WearRoute) -> Unit) {
    when (val current = route) {
        WearRoute.Home -> WearHomeScreen(store, onRoute)
        WearRoute.Albums -> WearAlbumListScreen(store, onRoute)
        WearRoute.Artists -> WearArtistListScreen(store, onRoute)
        WearRoute.Playlists -> WearPlaylistListScreen(store, onRoute)
        WearRoute.NowPlaying -> WearNowPlayingScreen(store, onRoute)
        is WearRoute.AlbumDetail -> WearTrackListScreen(
            store, WearPageId(WearPageKey.ALBUM_DETAIL, current.albumId),
            stringResource(R.string.wear_albums), onRoute,
        ) { onRoute(WearRoute.Albums) }
        is WearRoute.ArtistDetail -> WearTrackListScreen(
            store, WearPageId(WearPageKey.ARTIST_DETAIL, current.artistId),
            stringResource(R.string.wear_artists), onRoute,
        ) { onRoute(WearRoute.Artists) }
        is WearRoute.PlaylistDetail -> WearTrackListScreen(
            store, WearPageId(WearPageKey.PLAYLIST_DETAIL, current.playlistId),
            stringResource(R.string.wear_playlists), onRoute,
        ) { onRoute(WearRoute.Playlists) }
        is WearRoute.AddToPlaylist -> WearAddToPlaylistScreen(store, current.musicId, onRoute)
        WearRoute.Queue -> WearQueueScreen(store, onRoute)
        WearRoute.Search -> WearSearchScreen(store, onRoute)
        WearRoute.Settings -> WearSettingsScreen(store, onRoute)
    }
}

/** Centred screen title, inset so the round bezel never clips it. */
@Composable
internal fun WearTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.title3,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    )
}

/** Centred body note (loading / empty / offline honesty). */
@Composable
internal fun WearNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.body2,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/** One navigation chip (full-width, round-safe horizontal inset). */
internal fun ScalingLazyListScope.wearNavItem(
    label: String,
    route: WearRoute,
    onRoute: (WearRoute) -> Unit,
) {
    item {
        Chip(
            onClick = { onRoute(route) },
            label = { Text(label, maxLines = 1) },
            colors = ChipDefaults.secondaryChipColors(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
    }
}

/** Bottom open-on-phone button used by every non-home music screen (system back pops). */
internal fun ScalingLazyListScope.wearBackItem(onOpenOnPhone: () -> Unit) {
    item {
        androidx.wear.compose.material.Button(
            onClick = onOpenOnPhone,
            colors = androidx.wear.compose.material.ButtonDefaults.primaryButtonColors(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        ) {
            androidx.compose.foundation.layout.Row(
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                modifier = Modifier.fillMaxWidth(),
            ) {
                com.vayunmathur.library.ui.IconMobileArrowRight(tint = androidx.compose.ui.graphics.Color.White)
                Text("Open on phone", maxLines = 1, textAlign = TextAlign.Center)
            }
        }
    }
}

/**
 * Track rows for one page snapshot: tap plays the page's queue on the phone
 * starting at that track. A missing snapshot is an explicit loading/offline
 * note (never a blank list); an empty one is the synced-empty note.
 */
internal fun ScalingLazyListScope.wearTrackItems(
    onEnqueueOp: (WearMusicOp) -> Unit,
    page: WearPageId,
    snapshot: WearPageSnapshot?,
    playback: WearPlaybackState,
    onRoute: (WearRoute) -> Unit,
) {
    if (snapshot == null) {
        item { WearNote(stringResource(R.string.wear_loading)) }
        item { WearNote(stringResource(R.string.wear_no_phone)) }
        return
    }
    if (snapshot.tracks.isEmpty()) {
        item { WearNote(stringResource(R.string.wear_empty)) }
        return
    }
    items(snapshot.tracks, key = { it.id }) { track ->
        Chip(
            label = { Text((if (track.id == playback.trackId) "▶ " else "") + track.title, maxLines = 1) },
            secondaryLabel = { Text(track.artist, maxLines = 1) },
            onClick = {
                onEnqueueOp(
                    WearMusicOp(
                        WearOpKind.PLAY_TRACKS,
                        trackIds = snapshot.tracks.map { it.id },
                        startIndex = snapshot.tracks.indexOf(track),
                    ),
                )
                onRoute(WearRoute.NowPlaying)
            },
            colors = ChipDefaults.secondaryChipColors(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
    }
    if (snapshot.nextCursor.isNotEmpty()) {
        item {
            val context = LocalContext.current
            Chip(
                label = { Text(stringResource(R.string.wear_load_more), maxLines = 1) },
                onClick = { WearLinkBridge.requestPage(context, WearPageRequest(page, snapshot.nextCursor)) },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}
