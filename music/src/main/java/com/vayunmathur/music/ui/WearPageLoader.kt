package com.vayunmathur.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.music.sync.WearLinkBridge

/** Requests the first snapshot for [page] when the watch has not visited it yet. */
@Composable
fun WearPageLoader(store: WearMusicStore, page: WearPageId) {
    val context = LocalContext.current
    val pages by store.pages.collectAsState()
    LaunchedEffect(page, pages.containsKey(page)) {
        if (!pages.containsKey(page)) WearLinkBridge.requestPage(context, WearPageRequest(page))
    }
}
