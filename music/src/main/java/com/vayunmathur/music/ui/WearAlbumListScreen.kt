package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge
import kotlinx.coroutines.launch

/** Albums tab, mirroring the phone's Albums page ordering. */
@Composable
fun WearAlbumListScreen(store: WearMusicStore, onRoute: (WearRoute) -> Unit) {
    val context = LocalContext.current
    val page = WearPageId(WearPageKey.ALBUMS)
    WearPageLoader(store, page)
    val pages by store.pages.collectAsState()
    val linkState by WearLinkBridge.get(context).state.collectAsState()
    WearAlbumListContent(
        snapshot = pages[page],
        onRoute = onRoute,
        linkState = linkState,
        onLoadMore = { cursor -> WearLinkBridge.requestPage(context, WearPageRequest(page, cursor)) },
    )
}

/** Stateless albums body behind [WearAlbumListScreen]: snapshot is a parameter for previews. */
@Composable
internal fun WearAlbumListContent(
    snapshot: WearPageSnapshot?,
    onRoute: (WearRoute) -> Unit,
    linkState: WearLinkState = WearLinkState.Connected(""),
    onLoadMore: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val unknownArtist = stringResource(R.string.unknown_artist)
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(stringResource(R.string.wear_albums)) }
        if (snapshot == null) {
            item { WearNote(wearWaitingNote(linkState), isLiveStatus = true) }
        } else if (snapshot.albums.isEmpty()) {
            item { WearNote(stringResource(R.string.wear_empty)) }
        } else {
            itemsIndexed(snapshot.albums, key = { index, album -> "$index:${album.id}" }) { _, album ->
                Chip(
                    label = { Text(album.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = {
                        Text(
                            album.artistName.ifBlank { unknownArtist },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = { onRoute(WearRoute.AlbumDetail(album.id, album.name)) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            wearLoadMoreItem(snapshot.nextCursor, onLoadMore)
        }
        wearBackItem {
            scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) }
        }
    }
}
