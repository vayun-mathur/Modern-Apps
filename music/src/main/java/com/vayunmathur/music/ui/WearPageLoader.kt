package com.vayunmathur.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge

/**
 * Requests the first snapshot for [page] once the watch conduit reaches
 * [WearLinkState.Connected] and the page is not yet cached.
 */
@Composable
fun WearPageLoader(store: WearMusicStore, page: WearPageId) {
    val context = LocalContext.current
    val pages by store.pages.collectAsState()
    val linkState by WearLinkBridge.get(context).state.collectAsState()
    val hasPage = pages.containsKey(page)
    val isConnected = linkState is WearLinkState.Connected
    LaunchedEffect(page, hasPage, isConnected) {
        if (!hasPage && isConnected) {
            WearLinkBridge.requestPage(context, WearPageRequest(page))
        }
    }
}
