package com.vayunmathur.cast.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.cast.R
import com.vayunmathur.cast.platform.CastActions
import com.vayunmathur.cast.platform.CastUiState
import com.vayunmathur.cast.platform.MirrorPhase
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconScreenShare
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text

/**
 * Mirroring status and the one control that matters: start or stop.
 *
 * **No volume control any more.** Volume was the receiver's own, set over Cast's `receiver` namespace -
 * a namespace that does not exist in a protocol we define, and one whose only other use was for
 * speakers. A TV has its own remote.
 */
@Composable
fun CastMirrorStatusCard(
    state: CastUiState,
    actions: CastActions,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(statusLabel(state)),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            // Both degradations are worth saying out loud: a silent audio stream or a video-only cast
            // otherwise just looks broken.
            if (state.audioDegraded) {
                Notice(stringResource(R.string.cast_mirror_audio_degraded))
            }
            if (state.videoDegraded) {
                Notice(stringResource(R.string.cast_mirror_video_degraded))
            }
            state.failure?.let { Notice(it, isError = true) }
            if (state.isMirroring || state.mirrorPhase == MirrorPhase.Negotiating) {
                OutlinedButton(
                    onClick = actions::stopMirroring,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(R.string.cast_stop_mirroring),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Button(
                    onClick = actions::startMirroring,
                    enabled = state.canMirror,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    IconScreenShare(modifier = Modifier.clearAndSetSemantics {})
                    Text(
                        stringResource(R.string.cast_start_mirroring),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Notice(
    text: String,
    isError: Boolean = false,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color =
            if (isError) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private fun statusLabel(state: CastUiState): Int =
    when {
        state.isMirroring -> R.string.cast_status_mirroring
        state.mirrorPhase == MirrorPhase.Negotiating -> R.string.cast_status_starting
        state.mirrorPhase == MirrorPhase.Failed -> R.string.cast_status_failed
        else -> R.string.cast_status_ready
    }
