package com.vayunmathur.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge
import kotlinx.coroutines.launch

/** Watch-sized track list for album / artist / playlist detail pages. */
@Composable
fun WearTrackListScreen(
    store: WearMusicStore,
    page: WearPageId,
    title: String,
    onRoute: (WearRoute) -> Unit,
) {
    val context = LocalContext.current
    WearPageLoader(store, page)
    val pages by store.pages.collectAsState()
    val playback by store.playback.collectAsState()
    val linkState by WearLinkBridge.get(context).state.collectAsState()
    WearTrackListContent(
        page = page,
        title = title,
        snapshot = pages[page],
        playback = playback,
        onEnqueueOp = store::enqueueOp,
        onRoute = onRoute,
        linkState = linkState,
    )
}

/** Stateless track-list body behind [WearTrackListScreen]: snapshot/playback are parameters for previews. */
@Composable
internal fun WearTrackListContent(
    page: WearPageId,
    title: String,
    snapshot: WearPageSnapshot?,
    playback: WearPlaybackState,
    onEnqueueOp: (WearMusicOp) -> Unit,
    onRoute: (WearRoute) -> Unit,
    linkState: WearLinkState = WearLinkState.Connected(""),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(title) }
        wearTrackItems(
            onEnqueueOp = onEnqueueOp,
            page = page,
            snapshot = snapshot,
            playback = playback,
            onRoute = onRoute,
            linkState = linkState,
            sourceTitle = title,
        )
        wearBackItem {
            scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) }
        }
    }
}
