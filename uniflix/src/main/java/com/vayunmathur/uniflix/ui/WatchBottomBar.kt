package com.vayunmathur.uniflix.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFullscreen
import com.vayunmathur.library.ui.IconFullscreenExit
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconRotateLeft
import com.vayunmathur.library.ui.IconRotateRight
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.SliderDefaults
import com.vayunmathur.library.ui.Text

/** The bottom overlay: seeker with buffered track, transport and fullscreen. */
@Composable
internal fun WatchBottomBar(
    playerState: WatchPlayerState,
    isFullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = playerState.durationMs
    Column(
        modifier =
            modifier
                .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatWatchTime(playerState.positionMs),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                text = formatWatchTime(duration),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Spacer(Modifier.height(2.dp))
        Box(contentAlignment = Alignment.CenterStart) {
            Slider(
                value = if (duration > 0) playerState.bufferedMs.toFloat() else 0f,
                onValueChange = { },
                valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                colors =
                    SliderDefaults.colors(
                        thumbColor = Color.Transparent,
                        activeTrackColor = Color.White.copy(alpha = 0.3f),
                        inactiveTrackColor = Color.Transparent,
                    ),
            )
            Slider(
                value = if (duration > 0) playerState.positionMs.toFloat() else 0f,
                onValueChange = {
                    playerState.isDragging = true
                    playerState.positionMs = it.toLong()
                },
                onValueChangeFinished = {
                    playerState.seekTo(playerState.positionMs)
                    playerState.isDragging = false
                },
                valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                colors =
                    SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                    ),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { playerState.skipBy(-SKIP_MS) }) {
                IconRotateLeft(tint = Color.White, modifier = Modifier.size(28.dp))
            }
            IconButton(
                onClick = { playerState.togglePlay() },
                modifier = Modifier.padding(horizontal = 12.dp),
            ) {
                if (playerState.isPlaying) {
                    IconPause(tint = Color.White, modifier = Modifier.size(40.dp))
                } else {
                    IconPlay(tint = Color.White, modifier = Modifier.size(40.dp))
                }
            }
            IconButton(onClick = { playerState.skipBy(SKIP_MS) }) {
                IconRotateRight(tint = Color.White, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { onFullscreenChange(!isFullscreen) }) {
                if (isFullscreen) {
                    IconFullscreenExit(tint = Color.White)
                } else {
                    IconFullscreen(tint = Color.White)
                }
            }
        }
    }
}
