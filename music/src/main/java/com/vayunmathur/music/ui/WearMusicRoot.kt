package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.platform.PlaybackSource
import com.vayunmathur.music.sync.WearLinkBridge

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
            store,
            WearPageId(WearPageKey.ALBUM_DETAIL, current.albumId),
            current.albumName.ifBlank { stringResource(R.string.wear_albums) },
            onRoute,
        )
        is WearRoute.ArtistDetail -> WearTrackListScreen(
            store,
            WearPageId(WearPageKey.ARTIST_DETAIL, current.artistId),
            current.artistName.ifBlank { stringResource(R.string.wear_artists) },
            onRoute,
        )
        is WearRoute.PlaylistDetail -> WearTrackListScreen(
            store,
            WearPageId(WearPageKey.PLAYLIST_DETAIL, current.playlistId),
            current.playlistName.ifBlank { stringResource(R.string.wear_playlists) },
            onRoute,
        )
        is WearRoute.AddToPlaylist -> WearAddToPlaylistScreen(store, current.musicId, onRoute)
        WearRoute.Queue -> WearQueueScreen(store)
        WearRoute.Search -> WearSearchScreen(store, onRoute)
        WearRoute.Settings -> WearSettingsScreen(store)
    }
}

/** Centred screen title, inset so the round bezel never clips it. */
@Composable
internal fun WearTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.title3,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() },
    )
}

/** Centred body note (loading / empty / offline honesty). */
@Composable
internal fun WearNote(text: String, isLiveStatus: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.body2,
        textAlign = TextAlign.Center,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .then(
                    if (isLiveStatus) {
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    } else {
                        Modifier
                    },
                ),
    )
}

/** Honest status note when a page has not arrived yet, matching the conduit's link state. */
@Composable
internal fun wearWaitingNote(linkState: WearLinkState): String = when (linkState) {
    is WearLinkState.Connected, is WearLinkState.Connecting -> stringResource(R.string.wear_loading)
    WearLinkState.NotInstalled -> stringResource(R.string.wear_watch_app_missing)
    WearLinkState.BluetoothOff -> stringResource(R.string.wear_bluetooth_off)
    WearLinkState.NoBondedPeer -> stringResource(R.string.wear_no_paired_phone)
    WearLinkState.PermissionMissing,
    WearLinkState.Unavailable,
    WearLinkState.Stopped,
    is WearLinkState.Failed -> stringResource(R.string.wear_no_phone)
}

/** Maps a watch page to the phone's [PlaybackSource] id for queue-origin bookkeeping. */
internal fun wearPageSourceId(page: WearPageId): String = when (page.key) {
    WearPageKey.HOME, WearPageKey.TRACKS -> PlaybackSource.AllSongs.id
    WearPageKey.ALBUM_DETAIL -> PlaybackSource.Album(page.entityId).id
    WearPageKey.ARTIST_DETAIL -> PlaybackSource.Artist(page.entityId).id
    WearPageKey.PLAYLIST_DETAIL -> PlaybackSource.Playlist(page.entityId).id
    else -> ""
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
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            colors = ChipDefaults.secondaryChipColors(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
    }
}

/** Shared "Load more" pagination chip for any paginated watch list. */
internal fun ScalingLazyListScope.wearLoadMoreItem(
    nextCursor: String,
    onLoadMore: (String) -> Unit,
) {
    if (nextCursor.isEmpty()) return
    item {
        Chip(
            label = { Text(stringResource(R.string.wear_load_more), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            onClick = { onLoadMore(nextCursor) },
            colors = ChipDefaults.secondaryChipColors(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
    }
}

/** Bottom open-on-phone button used by every non-home music screen (system back pops). */
internal fun ScalingLazyListScope.wearBackItem(onOpenOnPhone: () -> Unit) {
    wearOpenOnPhoneItem(
        onClick = onOpenOnPhone,
        icon = {
            IconMobileArrowRight(
                tint = LocalContentColor.current,
            )
        },
    )
}

/**
 * Track rows for one page snapshot: tap plays the page's queue on the phone
 * starting at that track. A missing snapshot shows a link-state-honest note
 * (never spinning "Loading…" when disconnected); an empty one is the synced-empty note.
 */
internal fun ScalingLazyListScope.wearTrackItems(
    onEnqueueOp: (WearMusicOp) -> Unit,
    page: WearPageId,
    snapshot: WearPageSnapshot?,
    playback: WearPlaybackState,
    onRoute: (WearRoute) -> Unit,
    linkState: WearLinkState = WearLinkState.Connected(""),
    sourceTitle: String = "",
    onLoadMore: ((String) -> Unit)? = null,
) {
    if (snapshot == null) {
        item { WearNote(wearWaitingNote(linkState), isLiveStatus = true) }
        return
    }
    if (snapshot.tracks.isEmpty()) {
        item { WearNote(stringResource(R.string.wear_empty)) }
        return
    }
    val sourceId = wearPageSourceId(page)
    itemsIndexed(snapshot.tracks, key = { index, track -> "$index:${track.id}" }) { index, track ->
        val unknownArtist = stringResource(R.string.unknown_artist)
        val playingLabel = stringResource(R.string.wear_playing)
        val isCurrent = track.id == playback.trackId
        Chip(
            label = {
                Text(
                    (if (isCurrent) "▶ " else "") + track.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            secondaryLabel = {
                Text(
                    track.artist.ifBlank { unknownArtist },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            onClick = {
                onEnqueueOp(
                    WearMusicOp(
                        kind = WearOpKind.PLAY_TRACKS,
                        trackIds = snapshot.tracks.map { it.id },
                        startIndex = index,
                        entityId = page.entityId,
                        sourceName = sourceTitle,
                        sourceId = sourceId,
                    ),
                )
                onRoute(WearRoute.NowPlaying)
            },
            colors = ChipDefaults.secondaryChipColors(),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .then(
                        if (isCurrent) {
                            Modifier.semantics { stateDescription = playingLabel }
                        } else {
                            Modifier
                        },
                    ),
        )
    }
    if (snapshot.nextCursor.isNotEmpty()) {
        item {
            val context = LocalContext.current
            Chip(
                label = { Text(stringResource(R.string.wear_load_more), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                onClick = {
                    val handler = onLoadMore
                    if (handler != null) {
                        handler(snapshot.nextCursor)
                    } else {
                        WearLinkBridge.requestPage(context, WearPageRequest(page, snapshot.nextCursor))
                    }
                },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}
