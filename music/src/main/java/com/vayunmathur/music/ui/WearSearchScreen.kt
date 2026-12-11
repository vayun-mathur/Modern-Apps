package com.vayunmathur.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SEARCH_DEBOUNCE_MS = 300L
private const val MIN_SEARCH_CHARS = 2

/** Search page: typed/dictated query is debounced and sent to the phone; results stay in memory only. */
@Composable
fun WearSearchScreen(store: WearMusicStore, onRoute: (WearRoute) -> Unit) {
    val context = LocalContext.current
    val pages by store.pages.collectAsState()
    val playback by store.playback.collectAsState()
    val linkState by WearLinkBridge.get(context).state.collectAsState()
    WearSearchContent(
        initialQuery = "",
        snapshots = pages,
        playback = playback,
        onSearch = { next -> WearLinkBridge.requestSearch(context, next) },
        onLoadMore = { query, cursor -> WearLinkBridge.requestSearch(context, query, cursor) },
        onEnqueueOp = store::enqueueOp,
        onRoute = onRoute,
        linkState = linkState,
    )
}

/**
 * Stateless search body behind [WearSearchScreen]: results snapshot/playback and the
 * search sink are parameters, so previews render a literal fixture with no phone.
 */
@Composable
internal fun WearSearchContent(
    initialQuery: String,
    snapshots: Map<WearPageId, WearPageSnapshot>,
    playback: WearPlaybackState,
    onSearch: (String) -> Unit,
    onEnqueueOp: (WearMusicOp) -> Unit,
    onRoute: (WearRoute) -> Unit,
    linkState: WearLinkState = WearLinkState.Connected(""),
    onLoadMore: (String, String) -> Unit = { _, _ -> },
) {
    var query by rememberSaveable(initialQuery) { mutableStateOf(initialQuery) }
    val trimmedQuery = query.trim()
    val isConnected = linkState is WearLinkState.Connected
    val page = WearPageId(WearPageKey.SEARCH, query = trimmedQuery)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(trimmedQuery, isConnected) {
        if (trimmedQuery.length >= MIN_SEARCH_CHARS && isConnected) {
            delay(SEARCH_DEBOUNCE_MS)
            onSearch(trimmedQuery)
        }
    }

    val fieldShape = RoundedCornerShape(24.dp)
    val hintText = stringResource(R.string.wear_search_hint)

    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(stringResource(R.string.wear_search)) }
        item {
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (trimmedQuery.length >= MIN_SEARCH_CHARS && isConnected) {
                            onSearch(trimmedQuery)
                        }
                    },
                ),
                textStyle = TextStyle(color = MaterialTheme.colors.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colors.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .background(MaterialTheme.colors.surface, fieldShape)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colors.onSurfaceVariant.copy(alpha = 0.5f),
                        shape = fieldShape,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .semantics { contentDescription = hintText },
                decorationBox = { innerTextField ->
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = hintText,
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
        if (!isConnected && snapshots[page] == null) {
            item { WearNote(wearWaitingNote(linkState), isLiveStatus = true) }
        } else if (trimmedQuery.length >= MIN_SEARCH_CHARS) {
            wearTrackItems(
                onEnqueueOp = onEnqueueOp,
                page = page,
                snapshot = snapshots[page],
                playback = playback,
                onRoute = onRoute,
                linkState = linkState,
                onLoadMore = { cursor -> onLoadMore(trimmedQuery, cursor) },
            )
        }
        wearBackItem {
            scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) }
        }
    }
}
