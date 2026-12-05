package com.vayunmathur.music.ui
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import com.vayunmathur.music.sync.WearLinkBridge

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Text
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey

/** Add-to-playlist sheet (phone AddToPlaylistDialog): the op executes on the phone. */
@Composable
fun WearAddToPlaylistScreen(store: WearMusicStore, musicId: Long, onRoute: (WearRoute) -> Unit) {
    val page = WearPageId(WearPageKey.PLAYLISTS)
    WearPageLoader(store, page)
    val pages by store.pages.collectAsState()
    WearAddToPlaylistContent(snapshot = pages[page], onAdd = { playlistId -> store.enqueueOp(WearMusicOp(WearOpKind.ADD_TO_PLAYLIST, trackIds = listOf(musicId), entityId = playlistId)); onRoute(WearRoute.NowPlaying) }, onRoute = onRoute)
}

/** Stateless add-to-playlist body behind [WearAddToPlaylistScreen]: snapshot is a parameter for previews. */
@Composable
internal fun WearAddToPlaylistContent(snapshot: com.vayunmathur.library.wearlink.music.WearPageSnapshot?, onAdd: (Long) -> Unit, onRoute: (WearRoute) -> Unit) {
val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(stringResource(R.string.wear_add_to_playlist)) }
        if (snapshot == null) {
            item { WearNote(stringResource(R.string.wear_loading)) }
        } else if (snapshot.playlists.isEmpty()) {
            item { WearNote(stringResource(R.string.wear_empty)) }
        } else {
            items(snapshot.playlists, key = { it.id }) { playlist ->
                Chip(
                    label = { Text(playlist.name, maxLines = 1) },
                    onClick = {
                        onAdd(playlist.id)
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
        wearBackItem { scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) } }
    }
}
