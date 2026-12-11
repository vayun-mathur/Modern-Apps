package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.watch.wear.R

/** Formats a media timestamp in milliseconds as `m:ss` or `h:mm:ss`. */
internal fun formatMediaTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    val sec = seconds.toString().padStart(2, '0')
    return if (hours > 0L) {
        val min = minutes.toString().padStart(2, '0')
        "$hours:$min:$sec"
    } else {
        "$minutes:$sec"
    }
}

/** Pure rendering of the bridged media state (screenshot fixture surface). */
@Composable
fun MediaControlsContent(
    state: MediaControlsState,
    onOp: (MediaControlOp) -> Unit,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val fallbackTitle = stringResource(R.string.media_controls)
    Box(modifier = Modifier.fillMaxSize()) {
        ScalingLazyColumn(
            state = listState,
            contentPadding = WATCH_WEAR_LIST_CONTENT_PADDING,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            // Enclosing MediaControlsActivity binds the rotary crown to phone volume.
            rotaryScrollableBehavior = null,
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                ListHeader {
                    Text(
                        fallbackTitle,
                        modifier = Modifier.semantics { heading() },
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val session = state.active
            if (session == null) {
                item {
                    Text(
                        stringResource(
                            if (state.listenerGranted) R.string.media_nothing else R.string.media_grant_phone,
                        ),
                        style = MaterialTheme.typography.caption1,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                val primaryTitle =
                    session.title
                        .ifBlank { session.appLabel }
                        .ifBlank { fallbackTitle }
                val subtitle =
                    listOfNotNull(
                        session.artist.takeIf { it.isNotBlank() },
                        session.appLabel.takeIf { it.isNotBlank() && session.title.isNotBlank() },
                    ).joinToString(" · ")
                item {
                    Text(
                        primaryTitle,
                        style = MaterialTheme.typography.title3,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (subtitle.isNotEmpty()) {
                    item {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.caption1,
                            color = MaterialTheme.colors.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (session.durationMs > 0L) {
                    item {
                        val posText = formatMediaTime(session.positionMs)
                        val durText = formatMediaTime(session.durationMs)
                        val spokenProgress = stringResource(R.string.media_progress_cd, posText, durText)
                        Text(
                            stringResource(R.string.media_progress, posText, durText),
                            style = MaterialTheme.typography.caption2,
                            color = MaterialTheme.colors.onSurfaceVariant,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .semantics { contentDescription = spokenProgress },
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                item {
                    WearFilledButton(
                        label = stringResource(if (session.isPlaying) R.string.media_pause else R.string.media_play),
                        onClick = { onOp(MediaControlOp(MediaOpKind.PLAY_PAUSE, sessionId = session.id)) },
                    )
                }
                if (session.canSkipNext) {
                    item {
                        WearFilledButton(
                            label = stringResource(R.string.media_next),
                            onClick = { onOp(MediaControlOp(MediaOpKind.SKIP_NEXT, sessionId = session.id)) },
                        )
                    }
                }
                if (session.canSkipPrevious) {
                    item {
                        WearFilledButton(
                            label = stringResource(R.string.media_previous),
                            onClick = { onOp(MediaControlOp(MediaOpKind.SKIP_PREVIOUS, sessionId = session.id)) },
                        )
                    }
                }
                if (session.canSeek) {
                    item {
                        WearFilledButton(
                            label = stringResource(R.string.media_fwd10),
                            onClick = {
                                onOp(MediaControlOp(MediaOpKind.SEEK_BY, sessionId = session.id, deltaMs = 10_000L))
                            },
                        )
                    }
                    item {
                        WearFilledButton(
                            label = stringResource(R.string.media_back10),
                            onClick = {
                                onOp(MediaControlOp(MediaOpKind.SEEK_BY, sessionId = session.id, deltaMs = -10_000L))
                            },
                        )
                    }
                }
                if (state.maxVolume > 0) {
                    item {
                        val clampedVolume = state.volume.coerceIn(0, state.maxVolume)
                        val spokenVolume = stringResource(R.string.media_volume_cd, clampedVolume, state.maxVolume)
                        Text(
                            stringResource(R.string.media_volume, clampedVolume, state.maxVolume),
                            style = MaterialTheme.typography.caption1,
                            color = MaterialTheme.colors.onSurfaceVariant,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .semantics {
                                        contentDescription = spokenVolume
                                        liveRegion = LiveRegionMode.Polite
                                    },
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                item {
                    WearFilledButton(
                        label = stringResource(R.string.media_vol_up),
                        onClick = { onOp(MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = 1)) },
                    )
                }
                item {
                    WearFilledButton(
                        label = stringResource(R.string.media_vol_down),
                        onClick = { onOp(MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = -1)) },
                    )
                }
                val otherSessions = state.sessions.filter { it.id != session.id }
                if (otherSessions.isNotEmpty()) {
                    item {
                        ListHeader {
                            Text(
                                stringResource(R.string.media_other_players),
                                modifier = Modifier.semantics { heading() },
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    items(otherSessions, key = { it.id }) { other ->
                        val otherTitle =
                            other.title
                                .ifBlank { other.appLabel }
                                .ifBlank { fallbackTitle }
                        val otherApp = other.appLabel.takeIf { it.isNotBlank() && other.title.isNotBlank() }
                        Chip(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            onClick = { onOp(MediaControlOp(MediaOpKind.SELECT_SESSION, sessionId = other.id)) },
                            label = {
                                Text(
                                    otherTitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            secondaryLabel =
                                if (otherApp != null) {
                                    {
                                        Text(
                                            otherApp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                } else {
                                    null
                                },
                        )
                    }
                }
            }
        }
        PositionIndicator(scalingLazyListState = listState)
    }
}
