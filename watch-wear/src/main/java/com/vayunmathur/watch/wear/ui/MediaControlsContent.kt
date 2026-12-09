package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.watch.wear.R

/** Pure rendering of the bridged media state (screenshot fixture surface). */
@Composable
fun MediaControlsContent(
    state: MediaControlsState,
    onOp: (MediaControlOp) -> Unit,
) {
    ScalingLazyColumn(state = rememberScalingLazyListState(), modifier = Modifier.fillMaxWidth()) {
        item { ListHeader { Text(stringResource(R.string.media_controls), textAlign = TextAlign.Center) } }
        val session = state.active
        if (session == null) {
            item {
                Text(
                    stringResource(if (state.listenerGranted) R.string.media_nothing else R.string.media_grant_phone),
                    modifier = Modifier.padding(horizontal = 8.dp),
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            item {
                Text(
                    session.title.ifEmpty { session.appLabel },
                    modifier = Modifier.padding(horizontal = 8.dp),
                    textAlign = TextAlign.Center,
                )
            }
            if (session.artist.isNotEmpty()) {
                item {
                    Text(
                        session.artist,
                        modifier = Modifier.padding(horizontal = 8.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
            item {
                Text(
                    session.appLabel,
                    modifier = Modifier.padding(horizontal = 8.dp),
                    textAlign = TextAlign.Center,
                )
            }
            if (session.durationMs > 0L) {
                item {
                    Text(
                        stringResource(R.string.media_progress, session.positionMs / 1000L, session.durationMs / 1000L),
                        modifier = Modifier.padding(horizontal = 8.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
            if (session.canSeek) {
                item {
                    WearFilledButton(label = stringResource(R.string.media_back10), onClick = {
                        onOp(MediaControlOp(MediaOpKind.SEEK_BY, sessionId = session.id, deltaMs = -10_000L))
                    })
                }
                item {
                    WearFilledButton(label = stringResource(R.string.media_fwd10), onClick = {
                        onOp(MediaControlOp(MediaOpKind.SEEK_BY, sessionId = session.id, deltaMs = 10_000L))
                    })
                }
            }
            item {
                WearFilledButton(
                    label = stringResource(if (session.isPlaying) R.string.media_pause else R.string.media_play),
                    onClick = { onOp(MediaControlOp(MediaOpKind.PLAY_PAUSE, sessionId = session.id)) },
                )
            }
            if (session.canSkipPrevious) {
                item {
                    WearFilledButton(label = stringResource(R.string.media_previous), onClick = {
                        onOp(MediaControlOp(MediaOpKind.SKIP_PREVIOUS, sessionId = session.id))
                    })
                }
            }
            if (session.canSkipNext) {
                item {
                    WearFilledButton(label = stringResource(R.string.media_next), onClick = {
                        onOp(MediaControlOp(MediaOpKind.SKIP_NEXT, sessionId = session.id))
                    })
                }
            }
            item {
                WearFilledButton(label = stringResource(R.string.media_vol_down), onClick = {
                    onOp(MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = -1))
                })
            }
            item {
                WearFilledButton(
                    label = stringResource(R.string.media_volume, state.volume, state.maxVolume),
                    onClick = { onOp(MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = 1)) },
                )
            }
            state.sessions.filter { it.id != session.id }.forEach { other ->
                item {
                    WearFilledButton(label = other.title.ifEmpty { other.appLabel }, onClick = {
                        onOp(MediaControlOp(MediaOpKind.SELECT_SESSION, sessionId = other.id))
                    })
                }
            }
        }
    }
}
