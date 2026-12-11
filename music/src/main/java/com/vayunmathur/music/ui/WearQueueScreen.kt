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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge
import kotlinx.coroutines.launch

/** Up-next queue from the streamed playback state; tapping jumps via a phone op. */
@Composable
fun WearQueueScreen(store: WearMusicStore) {
    val playback by store.playback.collectAsState()
    WearQueueContent(playback = playback, onOp = store::enqueueOp)
}

/** Stateless queue body behind [WearQueueScreen]: playback is a parameter for previews. */
@Composable
internal fun WearQueueContent(
    playback: WearPlaybackState,
    onOp: (WearMusicOp) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val unknownArtist = stringResource(R.string.unknown_artist)
    val playingLabel = stringResource(R.string.wear_playing)
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(stringResource(R.string.wear_queue)) }
        if (playback.queue.isEmpty()) {
            item { WearNote(stringResource(R.string.wear_nothing_queued)) }
        } else {
            itemsIndexed(playback.queue, key = { index, track -> "$index:${track.id}" }) { index, track ->
                val isCurrent = index == playback.queueIndex
                Chip(
                    label = {
                        Text(
                            (if (isCurrent) "▶ " else "") + track.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = {
                        Text(
                            track.artist.ifBlank { unknownArtist },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = {
                        onOp(
                            WearMusicOp(
                                kind = WearOpKind.PLAY_TRACKS,
                                trackIds = playback.queue.map { it.id },
                                startIndex = index,
                                sourceName = playback.sourceName,
                            ),
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .then(
                                if (isCurrent) {
                                    Modifier.semantics { stateDescription = playingLabel }
                                } else {
                                    Modifier
                                },
                            ),
                )
            }
        }
        wearBackItem {
            scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) }
        }
    }
}
