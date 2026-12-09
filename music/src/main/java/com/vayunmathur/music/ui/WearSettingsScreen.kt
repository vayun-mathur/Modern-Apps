package com.vayunmathur.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge
import kotlinx.coroutines.launch

/** Library info page: the phone app has no settings page, so this shows sync/cache truth only. */
@Composable
fun WearSettingsScreen(store: WearMusicStore, onRoute: (WearRoute) -> Unit) {
    val context = LocalContext.current
    val pages by store.pages.collectAsState()
    val pending by store.pendingOps.collectAsState()
    val linkState by WearLinkBridge.get(context).state.collectAsState()
    WearSettingsContent(
        cachedPages = pages.keys.count { it.key != WearPageKey.SEARCH },
        pendingCount = pending.size,
        onRoute = onRoute,
        linkState = linkState,
    )
}

/** Stateless settings body behind [WearSettingsScreen]: counts are parameters for previews. */
@Composable
internal fun WearSettingsContent(
    cachedPages: Int,
    pendingCount: Int,
    onRoute: (WearRoute) -> Unit,
    linkState: WearLinkState = WearLinkState.Connected(""),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(stringResource(R.string.wear_settings)) }
        item { WearNote("Music and playback stay on your phone.") }
        item { WearNote("Cached pages: $cachedPages") }
        item { WearNote("Waiting for phone: $pendingCount") }
        if (linkState !is WearLinkState.Connected) {
            item { WearNote(wearWaitingNote(linkState)) }
        }
        wearBackItem {
            scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) }
        }
    }
}
