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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.vayunmathur.uniflix.R

/** The bottom overlay: seeker with buffered track, transport and fullscreen. */
@Composable
internal fun WatchBottomBar(
    playerState: WatchPlayerState,
    isFullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = playerState.durationMs
    val seekLabel = stringResource(R.string.seek_position)
    val rewindLabel = stringResource(R.string.rewind_ten_seconds)
    val forwardLabel = stringResource(R.string.forward_ten_seconds)
    val playPauseLabel = stringResource(if (playerState.isPlaying) R.string.pause else R.string.play)
    val fullscreenLabel = stringResource(
        if (isFullscreen) R.string.exit_fullscreen else R.string.enter_fullscreen,
    )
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
                enabled = false,
                modifier = Modifier.clearAndSetSemantics { },
                valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                colors =
                    SliderDefaults.colors(
                        disabledThumbColor = Color.Transparent,
                        disabledActiveTrackColor = Color.White.copy(alpha = 0.3f),
                        disabledInactiveTrackColor = Color.Transparent,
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
                modifier = Modifier.semantics { contentDescription = seekLabel },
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
            IconButton(
                onClick = { playerState.skipBy(-SKIP_MS) },
                modifier = Modifier.semantics { contentDescription = rewindLabel },
            ) {
                IconRotateLeft(tint = Color.White, modifier = Modifier.size(28.dp))
            }
            IconButton(
                onClick = { playerState.togglePlay() },
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .semantics { contentDescription = playPauseLabel },
            ) {
                if (playerState.isPlaying) {
                    IconPause(tint = Color.White, modifier = Modifier.size(40.dp))
                } else {
                    IconPlay(tint = Color.White, modifier = Modifier.size(40.dp))
                }
            }
            IconButton(
                onClick = { playerState.skipBy(SKIP_MS) },
                modifier = Modifier.semantics { contentDescription = forwardLabel },
            ) {
                IconRotateRight(tint = Color.White, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = { onFullscreenChange(!isFullscreen) },
                modifier = Modifier.semantics { contentDescription = fullscreenLabel },
            ) {
                if (isFullscreen) {
                    IconFullscreenExit(tint = Color.White)
                } else {
                    IconFullscreen(tint = Color.White)
                }
            }
        }
    }
}
