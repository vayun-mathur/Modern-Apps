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
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Text
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey

/** Albums tab, mirroring the phone's Albums page ordering. */
@Composable
fun WearAlbumListScreen(store: WearMusicStore, onRoute: (WearRoute) -> Unit) {
    val page = WearPageId(WearPageKey.ALBUMS)
    WearPageLoader(store, page)
    val pages by store.pages.collectAsState()
    WearAlbumListContent(snapshot = pages[page], onRoute = onRoute)
}

/** Stateless albums body behind [WearAlbumListScreen]: snapshot is a parameter for previews. */
@Composable
internal fun WearAlbumListContent(snapshot: com.vayunmathur.library.wearlink.music.WearPageSnapshot?, onRoute: (WearRoute) -> Unit) {
val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(stringResource(R.string.wear_albums)) }
        if (snapshot == null) {
            item { WearNote(stringResource(R.string.wear_loading)) }
        } else if (snapshot.albums.isEmpty()) {
            item { WearNote(stringResource(R.string.wear_empty)) }
        } else {
            items(snapshot.albums, key = { it.id }) { album ->
                Chip(
                    label = { Text(album.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text(album.artistName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { onRoute(WearRoute.AlbumDetail(album.id)) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
        wearBackItem { scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) } }
    }
}
