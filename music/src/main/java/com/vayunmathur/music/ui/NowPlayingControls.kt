package com.vayunmathur.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconRepeat
import com.vayunmathur.library.ui.IconRepeatOne
import com.vayunmathur.library.ui.IconShuffle
import com.vayunmathur.library.ui.IconSkipNext
import com.vayunmathur.library.ui.IconSkipPrevious
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.music.R
import com.vayunmathur.music.platform.MusicActions
import com.vayunmathur.music.platform.NowPlayingUiState
import com.vayunmathur.music.platform.formatDuration

/** Seek slider with spoken position/duration formatting and elapsed/total labels. */
@Composable
internal fun PlayerSeekSection(
    state: NowPlayingUiState,
    actions: MusicActions,
) {
    val resources = LocalResources.current
    val inspectMode = LocalInspectionMode.current
    val seekBarDesc = stringResource(R.string.a11y_seek_bar)
    val durationFormatted = formatDuration(state.durationMs)
    val currentSeekPosDesc =
        resources.getString(R.string.a11y_seek_position, formatDuration(state.positionMs), durationFormatted)
    Column {
        Box(
            modifier =
                if (inspectMode) {
                    Modifier.semantics { contentDescription = currentSeekPosDesc }
                } else {
                    Modifier
                },
        ) {
            Slider(
                value =
                    if (state.durationMs > 0) {
                        (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    },
                onValueChange = {
                    if (state.durationMs > 0) actions.seekTo((it * state.durationMs).toLong())
                },
                valueFormatter = { fraction ->
                    val currentMs = if (state.durationMs > 0) (fraction * state.durationMs).toLong() else 0L
                    resources.getString(R.string.a11y_seek_position, formatDuration(currentMs), durationFormatted)
                },
                modifier = Modifier.semantics { contentDescription = seekBarDesc },
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                formatDuration(state.positionMs),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                durationFormatted,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Repeat, previous, play/pause, next, and shuffle controls with accessible state semantics. */
@Composable
internal fun PlayerTransportRow(
    state: NowPlayingUiState,
    actions: MusicActions,
) {
    val inspectMode = LocalInspectionMode.current
    val repeatStateDesc =
        when (state.repeatMode) {
            Player.REPEAT_MODE_ONE -> stringResource(R.string.a11y_repeat_one)
            Player.REPEAT_MODE_ALL -> stringResource(R.string.a11y_repeat_all)
            else -> stringResource(R.string.a11y_repeat_off)
        }
    val shuffleStateDesc =
        stringResource(if (state.shuffle) R.string.a11y_shuffle_on else R.string.a11y_shuffle_off)

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { actions.toggleRepeat() },
            modifier =
                Modifier.semantics {
                    stateDescription = repeatStateDesc
                    if (inspectMode) contentDescription = repeatStateDesc
                },
        ) {
            val repeatTint =
                if (state.repeatMode != Player.REPEAT_MODE_OFF) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            when (state.repeatMode) {
                Player.REPEAT_MODE_ONE -> IconRepeatOne(tint = repeatTint)
                else -> IconRepeat(tint = repeatTint)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { actions.skipPrevious() }) {
                IconSkipPrevious(Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(16.dp))
            Box(
                Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable(role = Role.Button) { actions.togglePlayPause() },
                contentAlignment = Alignment.Center,
            ) {
                val tint = MaterialTheme.colorScheme.onPrimaryContainer
                if (state.isPlaying) IconPause(tint = tint) else IconPlay(tint = tint)
            }
            Spacer(Modifier.width(16.dp))
            IconButton(onClick = { actions.skipNext() }) {
                IconSkipNext(Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
        }

        IconButton(
            onClick = { actions.toggleShuffle() },
            modifier =
                Modifier.semantics {
                    toggleableState = ToggleableState(state.shuffle)
                    stateDescription = shuffleStateDesc
                    if (inspectMode) contentDescription = shuffleStateDesc
                },
        ) {
            IconShuffle(
                tint =
                    if (state.shuffle) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
    }
}
