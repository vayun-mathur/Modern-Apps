package com.vayunmathur.photos.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.VideoEditState
import com.vayunmathur.photos.domain.VIDEO_MAX_SPEED
import com.vayunmathur.photos.domain.VIDEO_MIN_SPEED
import com.vayunmathur.photos.domain.VIDEO_SPEED_PRESETS
import com.vayunmathur.photos.domain.VIDEO_TRIM_NUDGE_MS
import com.vayunmathur.photos.domain.VideoCropAspect
import com.vayunmathur.photos.domain.VideoExportResolution
import com.vayunmathur.photos.domain.formatSpeedLabel
import com.vayunmathur.photos.domain.formatVideoTimeTenths
import com.vayunmathur.photos.platform.VideoEditViewModel
import kotlin.math.abs

/**
 * Advanced video editor panel for playback speed (0.5x-2.0x) and export
 * resolution (Original / 1080p / 720p).
 */
@OptIn(UnstableApi::class)
@Composable
internal fun SpeedAndExportPanel(
    vm: VideoEditViewModel,
    state: VideoEditState,
) {
    SpeedAndExportPanelContent(
        playbackSpeed = state.playbackSpeed,
        exportResolution = state.exportResolution,
        onSpeedChange = { vm.setPlaybackSpeed(it) },
        onResolutionChange = { vm.setExportResolution(it) },
    )
}

@Composable
internal fun SpeedAndExportPanelContent(
    playbackSpeed: Float,
    exportResolution: VideoExportResolution,
    onSpeedChange: (Float) -> Unit,
    onResolutionChange: (VideoExportResolution) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.video_speed),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                formatSpeedLabel(playbackSpeed),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            VIDEO_SPEED_PRESETS.forEach { preset ->
                val selected = abs(playbackSpeed - preset) < 0.02f
                val label = formatSpeedLabel(preset)
                if (selected) {
                    Button(onClick = { onSpeedChange(preset) }) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    OutlinedButton(onClick = { onSpeedChange(preset) }) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Slider(
            value = playbackSpeed,
            onValueChange = onSpeedChange,
            valueRange = VIDEO_MIN_SPEED..VIDEO_MAX_SPEED,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.video_export_resolution),
            color = Color.White,
            style = MaterialTheme.typography.titleSmall,
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VideoExportResolution.entries.forEach { res ->
                val selected = exportResolution == res
                val label = videoResolutionLabel(res)
                if (selected) {
                    Button(onClick = { onResolutionChange(res) }) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    OutlinedButton(onClick = { onResolutionChange(res) }) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Fine frame-accurate -0.1s / +0.1s trim nudge controls for Start and End. */
@Composable
internal fun TrimNudgeControls(
    startMs: Long,
    endMs: Long,
    enabled: Boolean,
    onNudgeStart: (Long) -> Unit,
    onNudgeEnd: (Long) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TrimNudgeRow(
            label = stringResource(R.string.video_trim_start),
            timeText = formatVideoTimeTenths(startMs),
            enabled = enabled,
            onMinus = { onNudgeStart(-VIDEO_TRIM_NUDGE_MS) },
            onPlus = { onNudgeStart(VIDEO_TRIM_NUDGE_MS) },
        )
        TrimNudgeRow(
            label = stringResource(R.string.video_trim_end),
            timeText = formatVideoTimeTenths(endMs),
            enabled = enabled,
            onMinus = { onNudgeEnd(-VIDEO_TRIM_NUDGE_MS) },
            onPlus = { onNudgeEnd(VIDEO_TRIM_NUDGE_MS) },
        )
    }
}

@Composable
private fun TrimNudgeRow(
    label: String,
    timeText: String,
    enabled: Boolean,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            timeText,
            color = Color.LightGray,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        SmallButton(label = "-0.1s", enabled = enabled, onClick = onMinus)
        SmallButton(label = "+0.1s", enabled = enabled, onClick = onPlus)
    }
}

/** Compact aspect-ratio quick-chips shared by Simple and Advanced video editors. */
@Composable
internal fun VideoAspectChipsRow(
    selectedAspect: VideoCropAspect,
    onSelectAspect: (VideoCropAspect) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VideoCropAspect.entries.forEach { aspect ->
            SelectableChip(
                label = videoAspectLabel(aspect),
                selected = selectedAspect == aspect,
                onClick = { onSelectAspect(aspect) },
                cornerRadius = 16.dp,
                horizontalPadding = 14.dp,
            )
        }
    }
}

@Composable
internal fun videoAspectLabel(aspect: VideoCropAspect): String = when (aspect) {
    VideoCropAspect.Free -> stringResource(R.string.video_aspect_free)
    VideoCropAspect.Square -> "1:1"
    VideoCropAspect.Landscape16x9 -> "16:9"
    VideoCropAspect.Portrait9x16 -> "9:16"
}

@Composable
internal fun videoResolutionLabel(resolution: VideoExportResolution): String = when (resolution) {
    VideoExportResolution.Original -> stringResource(R.string.video_resolution_original)
    VideoExportResolution.P1080 -> "1080p"
    VideoExportResolution.P720 -> "720p"
}
