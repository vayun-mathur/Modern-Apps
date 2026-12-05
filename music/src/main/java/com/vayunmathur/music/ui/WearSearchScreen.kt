package com.vayunmathur.music.ui
import kotlinx.coroutines.launch

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.music.sync.WearLinkBridge

/** Search page: typed/dictated query is sent to the phone; paged results render as a track page. */
@Composable
fun WearSearchScreen(store: WearMusicStore, onRoute: (WearRoute) -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val pages by store.pages.collectAsState()
    val playback by store.playback.collectAsState()
    val page = WearPageId(WearPageKey.SEARCH, query = query)
    WearSearchContent(
        initialQuery = query,
        snapshots = pages,
        playback = playback,
        onSearch = { next -> if (next.length >= 2) WearLinkBridge.requestSearch(context, next) },
        onEnqueueOp = store::enqueueOp,
        onRoute = onRoute,
    )
}

/**
 * Stateless search body behind [WearSearchScreen]: results snapshot/playback and the
 * search sink are parameters, so previews render a literal fixture with no phone.
 */
@Composable
internal fun WearSearchContent(
    initialQuery: String,
    snapshots: Map<WearPageId, com.vayunmathur.library.wearlink.music.WearPageSnapshot>,
    playback: com.vayunmathur.library.wearlink.music.WearPlaybackState,
    onSearch: (String) -> Unit,
    onEnqueueOp: (com.vayunmathur.library.wearlink.music.WearMusicOp) -> Unit,
    onRoute: (WearRoute) -> Unit,
) {
    var query by remember { mutableStateOf(initialQuery) }
    val page = WearPageId(WearPageKey.SEARCH, query = query)
    val context = LocalContext.current

    val scope = androidx.compose.runtime.rememberCoroutineScope()

    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(stringResource(R.string.wear_search)) }
        item {
            BasicTextField(
                value = query,
                onValueChange = { next ->
                    query = next
                    onSearch(next)
                },
                textStyle = TextStyle(color = MaterialTheme.colors.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colors.onSurface),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        if (query.length < 2) {
            item { WearNote(stringResource(R.string.wear_search)) }
        } else {
            wearTrackItems(onEnqueueOp, page, snapshots[page], playback, onRoute)
        }
        wearBackItem { scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) } }
    }
}
