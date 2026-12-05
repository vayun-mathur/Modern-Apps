package com.vayunmathur.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.music.sync.WearLinkBridge
import kotlinx.coroutines.launch
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.library.wearlink.music.WearPageId

/** Watch-sized track list for album / artist / playlist detail pages. */
@Composable
fun WearTrackListScreen(
    store: WearMusicStore,
    page: WearPageId,
    title: String,
    onRoute: (WearRoute) -> Unit,
    onBack: () -> Unit,
) {
    WearPageLoader(store, page)
    val pages by store.pages.collectAsState()
    val playback by store.playback.collectAsState()
    WearTrackListContent(page = page, title = title, snapshot = pages[page], playback = playback, onEnqueueOp = store::enqueueOp, onRoute = onRoute, onBack = onBack)
}

/** Stateless track-list body behind [WearTrackListScreen]: snapshot/playback are parameters for previews. */
@Composable
internal fun WearTrackListContent(
    page: WearPageId,
    title: String,
    snapshot: com.vayunmathur.library.wearlink.music.WearPageSnapshot?,
    playback: com.vayunmathur.library.wearlink.music.WearPlaybackState,
    onEnqueueOp: (com.vayunmathur.library.wearlink.music.WearMusicOp) -> Unit,
    onRoute: (WearRoute) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(title) }
        wearTrackItems(onEnqueueOp, page, snapshot, playback, onRoute)
        wearBackItem { scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) } }
    }
}
