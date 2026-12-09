package com.vayunmathur.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge

/**
 * Watch home: library navigation first (albums/artists/playlists/search/
 * now-playing/about), then the Songs page. Before this hub existed the
 * Albums/Artists/Playlists/Search/Settings routes were unreachable.
 */
@Composable
fun WearHomeScreen(store: WearMusicStore, onRoute: (WearRoute) -> Unit) {
    val context = LocalContext.current
    val page = WearPageId(WearPageKey.HOME)
    WearPageLoader(store, page)
    val pages by store.pages.collectAsState()
    val playback by store.playback.collectAsState()
    val linkState by WearLinkBridge.get(context).state.collectAsState()
    WearHomeContent(
        page = page,
        snapshot = pages[page],
        playback = playback,
        onEnqueueOp = store::enqueueOp,
        onRoute = onRoute,
        linkState = linkState,
    )
}

/**
 * Stateless home body behind [WearHomeScreen]: page snapshot and playback state are
 * parameters, so Compose previews (src/screenshotTest) render literal fixtures with
 * no store or phone.
 */
@Composable
internal fun WearHomeContent(
    page: WearPageId,
    snapshot: WearPageSnapshot?,
    playback: WearPlaybackState,
    onEnqueueOp: (WearMusicOp) -> Unit,
    onRoute: (WearRoute) -> Unit,
    linkState: WearLinkState = WearLinkState.Connected(""),
) {
    // Hoisted: ScalingLazyColumn's scope lambda is not a @Composable context.
    val appName = stringResource(R.string.app_name)
    val nowPlayingLabel = stringResource(R.string.wear_now_playing)
    val albumsLabel = stringResource(R.string.wear_albums)
    val artistsLabel = stringResource(R.string.wear_artists)
    val playlistsLabel = stringResource(R.string.wear_playlists)
    val searchLabel = stringResource(R.string.wear_search)
    val settingsLabel = stringResource(R.string.wear_settings)
    val songsLabel = stringResource(R.string.wear_songs)
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(appName) }
        wearNavItem(nowPlayingLabel, WearRoute.NowPlaying, onRoute)
        wearNavItem(albumsLabel, WearRoute.Albums, onRoute)
        wearNavItem(artistsLabel, WearRoute.Artists, onRoute)
        wearNavItem(playlistsLabel, WearRoute.Playlists, onRoute)
        wearNavItem(searchLabel, WearRoute.Search, onRoute)
        wearNavItem(settingsLabel, WearRoute.Settings, onRoute)
        item { WearTitle(songsLabel) }
        wearTrackItems(
            onEnqueueOp = onEnqueueOp,
            page = page,
            snapshot = snapshot,
            playback = playback,
            onRoute = onRoute,
            linkState = linkState,
            sourceTitle = songsLabel,
        )
    }
}
