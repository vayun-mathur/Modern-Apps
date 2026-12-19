package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.library.ui.IconFastForward
import com.vayunmathur.library.ui.IconFastRewind
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconSkipNext
import com.vayunmathur.library.ui.IconSkipPrevious
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.domain.NowPlayingLayoutMetrics

private const val SEEK_STEP_MS = 10_000L
private const val PROGRESS_TRACK_ALPHA = 0.14f
private val PROGRESS_RING_STROKE = 4.dp

/**
 * Middle transport band of the single-screen Now Playing layout: left
 * previous/rewind button, center Play/Pause button wrapped in a determinate
 * circular progress ring, and right next/forward button.
 */
@Composable
fun MediaControlsTransportRow(
    session: MediaSessionSnapshot,
    metrics: NowPlayingLayoutMetrics,
    onOp: (MediaControlOp) -> Unit,
) {
    val leftIsRewind = !session.canSkipPrevious && session.canSeek
    val rightIsForward = !session.canSkipNext && session.canSeek
    val leftEnabled = session.canSkipPrevious || session.canSeek
    val rightEnabled = session.canSkipNext || session.canSeek
    val leftLabel = stringResource(if (leftIsRewind) R.string.media_back10 else R.string.media_previous)
    val rightLabel = stringResource(if (rightIsForward) R.string.media_fwd10 else R.string.media_next)
    val playPauseLabel = stringResource(if (session.isPlaying) R.string.media_pause else R.string.media_play)

    Box(
        modifier = Modifier.fillMaxWidth().height(metrics.controlRowHeightDp.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = metrics.controlRowHorizontalPaddingDp.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.controlRowSpacingDp.dp),
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                TransportSideButton(
                    label = leftLabel,
                    enabled = leftEnabled,
                    metrics = metrics,
                    onClick = {
                        val op =
                            if (leftIsRewind) {
                                MediaControlOp(MediaOpKind.SEEK_BY, sessionId = session.id, deltaMs = -SEEK_STEP_MS)
                            } else {
                                MediaControlOp(MediaOpKind.SKIP_PREVIOUS, sessionId = session.id)
                            }
                        onOp(op)
                    },
                ) {
                    val tint = LocalContentColor.current
                    val iconMod = Modifier.size(metrics.sideIconSizeDp.dp).clearAndSetSemantics {}
                    if (leftIsRewind) IconFastRewind(iconMod, tint) else IconSkipPrevious(iconMod, tint)
                }
            }
            PlayPauseWithProgressRing(
                session = session,
                label = playPauseLabel,
                metrics = metrics,
                onClick = { onOp(MediaControlOp(MediaOpKind.PLAY_PAUSE, sessionId = session.id)) },
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                TransportSideButton(
                    label = rightLabel,
                    enabled = rightEnabled,
                    metrics = metrics,
                    onClick = {
                        val op =
                            if (rightIsForward) {
                                MediaControlOp(MediaOpKind.SEEK_BY, sessionId = session.id, deltaMs = SEEK_STEP_MS)
                            } else {
                                MediaControlOp(MediaOpKind.SKIP_NEXT, sessionId = session.id)
                            }
                        onOp(op)
                    },
                ) {
                    val tint = LocalContentColor.current
                    val iconMod = Modifier.size(metrics.sideIconSizeDp.dp).clearAndSetSemantics {}
                    if (rightIsForward) IconFastForward(iconMod, tint) else IconSkipNext(iconMod, tint)
                }
            }
        }
    }
}

@Composable
private fun TransportSideButton(
    label: String,
    enabled: Boolean,
    metrics: NowPlayingLayoutMetrics,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.secondaryButtonColors(),
        modifier =
            Modifier
                .size(metrics.sideButtonSizeDp.dp)
                .semantics { contentDescription = label },
    ) {
        icon()
    }
}

@Composable
private fun PlayPauseWithProgressRing(
    session: MediaSessionSnapshot,
    label: String,
    metrics: NowPlayingLayoutMetrics,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier.size(metrics.progressRingSizeDp.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (session.durationMs > 0L) {
            val fraction = (session.positionMs.toFloat() / session.durationMs.toFloat()).coerceIn(0f, 1f)
            CircularProgressIndicator(
                progress = fraction,
                modifier = Modifier.fillMaxSize(),
                indicatorColor = MaterialTheme.colors.primary,
                trackColor = MaterialTheme.colors.onSurface.copy(alpha = PROGRESS_TRACK_ALPHA),
                strokeWidth = PROGRESS_RING_STROKE,
            )
        }
        Button(
            onClick = onClick,
            shape = CircleShape,
            colors = ButtonDefaults.primaryButtonColors(),
            modifier =
                Modifier
                    .size(metrics.playButtonSizeDp.dp)
                    .semantics { contentDescription = label },
        ) {
            val tint = LocalContentColor.current
            val iconMod = Modifier.size(metrics.playIconSizeDp.dp).clearAndSetSemantics {}
            if (session.isPlaying) IconPause(iconMod, tint) else IconPlay(iconMod, tint)
        }
    }
}
