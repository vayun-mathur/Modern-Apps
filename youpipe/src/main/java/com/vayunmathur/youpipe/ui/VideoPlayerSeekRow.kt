package com.vayunmathur.youpipe.ui

import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFullscreen
import com.vayunmathur.library.ui.IconFullscreenExit
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.SliderDefaults
import com.vayunmathur.library.ui.Text
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.domain.AiSegment

/**
 * The seek row pinned to the bottom of the controls overlay: elapsed/total times,
 * the buffered and position sliders with sponsor-segment markers, and the
 * lock/fullscreen buttons.
 *
 * When [useNotificationStyle] is set (Settings > Player), the sliders are swapped for
 * [VideoPlayerNotificationProgressBar]: a slim notification-style two-state
 * (playing/paused) bar with tap-to-seek.
 */
@Composable
internal fun VideoPlayerSeekRow(
    currentPosition: Long,
    bufferedPosition: Long,
    duration: Long,
    isPlaying: Boolean,
    useNotificationStyle: Boolean,
    sponsorSegments: List<AiSegment>,
    onSeekChange: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    onSeekTo: (Long) -> Unit,
    isFullscreen: Boolean,
    onLock: () -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seekBarDescription = stringResource(R.string.cd_seek_bar)
    val lockControlsDescription = stringResource(R.string.cd_lock_controls)
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = DateUtils.formatElapsedTime(currentPosition / 1000),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
                Text(
                    text = DateUtils.formatElapsedTime(duration / 1000),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Box(contentAlignment = Alignment.CenterStart) {
                if (useNotificationStyle) {
                    VideoPlayerNotificationProgressBar(
                        currentPosition = currentPosition,
                        bufferedPosition = bufferedPosition,
                        duration = duration,
                        isPlaying = isPlaying,
                        sponsorSegments = sponsorSegments,
                        onSeekTo = onSeekTo,
                    )
                } else {
                    Slider(
                        value = if (duration > 0) bufferedPosition.toFloat() else 0f,
                        onValueChange = { },
                        enabled = false,
                        valueRange = 0f..(duration.toFloat().coerceAtLeast(1f)),
                        modifier = Modifier.clearAndSetSemantics {},
                        colors = SliderDefaults.colors(
                            thumbColor = Color.Transparent,
                            disabledThumbColor = Color.Transparent,
                            activeTrackColor = Color.White.copy(alpha = 0.3f),
                            disabledActiveTrackColor = Color.White.copy(alpha = 0.3f),
                            inactiveTrackColor = Color.Transparent,
                            disabledInactiveTrackColor = Color.Transparent,
                        ),
                    )
                    if (duration > 0) {
                        Canvas(modifier = Modifier.fillMaxWidth().height(4.dp).padding(horizontal = 20.dp)) {
                            sponsorSegments.forEach { segment ->
                                val startX = ((segment.start.toFloat() / duration) * size.width).coerceIn(0f, size.width)
                                val endX = ((segment.end.toFloat() / duration) * size.width).coerceIn(0f, size.width)
                                if (endX > startX) {
                                    drawRect(
                                        color = Color.Yellow.copy(alpha = 0.7f),
                                        topLeft = Offset(startX, 0f),
                                        size = Size(endX - startX, size.height)
                                    )
                                }
                            }
                        }
                    }
                    Slider(
                        value = if (duration > 0) currentPosition.toFloat() else 0f,
                        onValueChange = { onSeekChange(it.toLong()) },
                        onValueChangeFinished = onSeekFinished,
                        valueRange = 0f..(duration.toFloat().coerceAtLeast(1f)),
                        modifier = Modifier.semantics { contentDescription = seekBarDescription },
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                        )
                    )
                }
            }
        }
        Spacer(Modifier.padding(4.dp))
        if (isFullscreen) {
            IconButton(
                onClick = onLock,
                modifier = Modifier.semantics { contentDescription = lockControlsDescription },
            ) {
                IconLock(tint = Color.White, modifier = Modifier.clearAndSetSemantics {})
            }
        }
        IconButton({ onFullscreenChange(!isFullscreen) }) {
            if (isFullscreen) IconFullscreenExit() else IconFullscreen()
        }
    }
}

/** How far one double-tap on either side of the player moves playback. */
internal const val DOUBLE_TAP_SKIP_MS = 10_000L

/**
 * Where a double-tap skip lands, given the position at tap time.
 *
 * Pure so it is unit-testable; the gesture handler reads the live player position and clamps here.
 * An unknown duration ([durationMs] <= 0, e.g. `C.TIME_UNSET`) means forward seeks are unbounded
 * and backward seeks still floor at zero.
 */
internal fun doubleTapSeekTarget(currentPosition: Long, durationMs: Long, forward: Boolean): Long {
    val end = durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
    return if (forward) {
        (currentPosition + DOUBLE_TAP_SKIP_MS).coerceAtMost(end)
    } else {
        (currentPosition - DOUBLE_TAP_SKIP_MS).coerceAtLeast(0L)
    }
}
