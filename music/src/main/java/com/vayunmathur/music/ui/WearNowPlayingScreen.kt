package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconRepeat
import com.vayunmathur.library.ui.IconRepeatOne
import com.vayunmathur.library.ui.IconRotateLeft
import com.vayunmathur.library.ui.IconRotateRight
import com.vayunmathur.library.ui.IconShuffle
import com.vayunmathur.library.ui.IconSkipNext
import com.vayunmathur.library.ui.IconSkipPrevious
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.music.R
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SEEK_STEP_MS = 30_000L
private const val POSITION_TICK_MS = 1_000L

/** Now-playing (phone Route.Song): transport ops go to the phone player; no audio plays here. */
@Composable
fun WearNowPlayingScreen(store: WearMusicStore, onRoute: (WearRoute) -> Unit) {
    val playback by store.playback.collectAsState()
    WearNowPlayingContent(playback = playback, onOp = store::enqueueOp, onRoute = onRoute)
}

/**
 * Stateless now-playing body behind [WearNowPlayingScreen]: playback state and the
 * op sink are parameters, so Compose previews (src/screenshotTest) render a literal
 * fixture with no store or phone.
 */
@Composable
internal fun WearNowPlayingContent(
    playback: WearPlaybackState,
    onOp: (WearMusicOp) -> Unit,
    onRoute: (WearRoute) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var nowMs by remember(playback.positionUpdatedAtMs, playback.positionMs, playback.isPlaying) {
        mutableLongStateOf(playback.positionUpdatedAtMs)
    }
    LaunchedEffect(playback.isPlaying, playback.positionUpdatedAtMs, playback.positionMs, playback.durationMs) {
        if (!playback.isPlaying || playback.positionUpdatedAtMs <= 0L) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(POSITION_TICK_MS)
        }
    }
    val displayedPositionMs = effectiveWearPositionMs(playback, nowMs)
    val unknownArtist = stringResource(R.string.unknown_artist)
    val repeatModeText = when (playback.repeatMode) {
        1 -> stringResource(R.string.wear_repeat_one)
        2 -> stringResource(R.string.wear_repeat_all)
        else -> stringResource(R.string.wear_repeat_off)
    }

    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item { WearTitle(stringResource(R.string.wear_now_playing)) }
        item {
            Text(
                playback.title.ifEmpty { stringResource(R.string.wear_nothing_playing) },
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        if (playback.title.isNotBlank()) {
            item {
                Text(
                    playback.artist.ifBlank { unknownArtist },
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        }
        if (playback.album.isNotBlank()) {
            item {
                Text(
                    playback.album,
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        }
        item {
            Text(
                formatMs(displayedPositionMs) + " / " + formatMs(playback.durationMs),
                style = MaterialTheme.typography.body2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        item {
            WearFilledButton(
                label = stringResource(if (playback.isPlaying) R.string.wear_pause else R.string.wear_play),
                onClick = { onOp(WearMusicOp(WearOpKind.TOGGLE_PLAY_PAUSE)) },
                icon = {
                    val tint = LocalContentColor.current
                    if (playback.isPlaying) IconPause(tint = tint) else IconPlay(tint = tint)
                },
            )
        }
        item {
            WearFilledButton(
                label = stringResource(R.string.wear_previous),
                onClick = { onOp(WearMusicOp(WearOpKind.SKIP_PREVIOUS)) },
                icon = { IconSkipPrevious(tint = LocalContentColor.current) },
            )
        }
        item {
            WearFilledButton(
                label = stringResource(R.string.wear_next),
                onClick = { onOp(WearMusicOp(WearOpKind.SKIP_NEXT)) },
                icon = { IconSkipNext(tint = LocalContentColor.current) },
            )
        }
        item {
            WearFilledButton(
                label = stringResource(R.string.wear_seek_back),
                onClick = {
                    val target = clampWearSeekPosition(displayedPositionMs, -SEEK_STEP_MS, playback.durationMs)
                    onOp(WearMusicOp(WearOpKind.SEEK, positionMs = target))
                },
                icon = { IconRotateLeft(tint = LocalContentColor.current) },
            )
        }
        item {
            WearFilledButton(
                label = stringResource(R.string.wear_seek_forward),
                onClick = {
                    val target = clampWearSeekPosition(displayedPositionMs, SEEK_STEP_MS, playback.durationMs)
                    onOp(WearMusicOp(WearOpKind.SEEK, positionMs = target))
                },
                icon = { IconRotateRight(tint = LocalContentColor.current) },
            )
        }
        item {
            val shuffleState = stringResource(if (playback.shuffle) R.string.wear_on else R.string.wear_off)
            WearFilledButton(
                label = stringResource(R.string.wear_shuffle) + ": " + shuffleState,
                onClick = { onOp(WearMusicOp(WearOpKind.TOGGLE_SHUFFLE)) },
                modifier = Modifier.semantics { toggleableState = ToggleableState(playback.shuffle) },
                icon = { IconShuffle(tint = LocalContentColor.current) },
            )
        }
        item {
            WearFilledButton(
                label = stringResource(R.string.wear_repeat) + ": " + repeatModeText,
                onClick = { onOp(WearMusicOp(WearOpKind.CYCLE_REPEAT)) },
                icon = {
                    val tint = LocalContentColor.current
                    if (playback.repeatMode == 1) IconRepeatOne(tint = tint) else IconRepeat(tint = tint)
                },
            )
        }
        item {
            Chip(
                label = { Text(stringResource(R.string.wear_queue), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                onClick = { onRoute(WearRoute.Queue) },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
        playback.trackId?.let { trackId ->
            item {
                Chip(
                    label = { Text(stringResource(R.string.wear_add_to_playlist), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { onRoute(WearRoute.AddToPlaylist(trackId)) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
        if (playback.lyricsSnippet.isNotEmpty()) {
            item { WearNote(playback.lyricsSnippet) }
        }
        wearBackItem {
            scope.launch { WearLinkBridge.get(context).sendMessage("/music/open-on-phone", ByteArray(0)) }
        }
    }
}

/** Clamps a relative watch seek to `0..durationMs` (or `>= 0` when duration is unknown). */
internal fun clampWearSeekPosition(
    currentPositionMs: Long,
    deltaMs: Long,
    durationMs: Long,
): Long {
    val target = (currentPositionMs + deltaMs).coerceAtLeast(0L)
    return if (durationMs > 0L) target.coerceAtMost(durationMs) else target
}

/** Interpolates elapsed playback position when playing and stamped with [WearPlaybackState.positionUpdatedAtMs]. */
internal fun effectiveWearPositionMs(playback: WearPlaybackState, nowMs: Long): Long {
    val elapsed = if (playback.isPlaying && playback.positionUpdatedAtMs > 0L) {
        (nowMs - playback.positionUpdatedAtMs).coerceAtLeast(0L)
    } else {
        0L
    }
    val raw = (playback.positionMs + elapsed).coerceAtLeast(0L)
    return if (playback.durationMs > 0L) raw.coerceAtMost(playback.durationMs) else raw
}

/** Human-readable repeat mode tag mirroring Media3 constants (`0=off`, `1=one`, `2=all`). */
internal fun wearRepeatModeLabel(repeatMode: Int): String = when (repeatMode) {
    1 -> "one"
    2 -> "all"
    else -> "off"
}

private fun formatMs(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000
    return (totalSeconds / 60).toString() + ":" + (totalSeconds % 60).toString().padStart(2, '0')
}
