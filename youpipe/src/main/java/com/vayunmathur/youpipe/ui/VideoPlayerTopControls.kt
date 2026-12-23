package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCast
import com.vayunmathur.library.ui.IconCastConnected
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconRemove
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.domain.PlaybackSpeedPolicy
private fun Modifier.chipPillBackground(): Modifier =
    size(32.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(4.dp))

/**
 * The row of picker chips drawn top-right over the video: quality, audio language,
 * captions, cast, chapters and the playback speed menu.
 */
@Composable
internal fun VideoPlayerTopControls(
    hasAudio: Boolean,
    languages: List<String>,
    languageEntries: List<Pair<String, String>>,
    language: String,
    onLanguageChange: (String) -> Unit,
    isVideoMenuExpanded: Boolean,
    onVideoMenuExpandedChange: (Boolean) -> Unit,
    isLanguageMenuExpanded: Boolean,
    onLanguageMenuExpandedChange: (Boolean) -> Unit,
    isCaptionMenuExpanded: Boolean,
    onCaptionMenuExpandedChange: (Boolean) -> Unit,
    isSpeedMenuExpanded: Boolean,
    onSpeedMenuExpandedChange: (Boolean) -> Unit,
    currentVideoStream: VideoStream,
    onVideoStreamChange: (VideoStream) -> Unit,
    videoStreams: List<VideoStream>,
    subtitles: List<SubtitleTrack>,
    selectedSubtitle: SubtitleTrack?,
    onSubtitleChange: (SubtitleTrack?) -> Unit,
    segments: List<VideoChapter>,
    onChapterMenuVisibleChange: (Boolean) -> Unit,
    playbackSpeed: Float,
    onSpeedChange: (Float) -> Unit,
    isCasting: Boolean,
    onCastClick: () -> Unit,
) {
    val qualityLabel = stringResource(R.string.label_quality)
    val languageLabel = stringResource(R.string.language)
    val captionsLabel = stringResource(R.string.label_captions)
    val chaptersLabel = stringResource(R.string.tv_section_chapters)
    val speedLabel = stringResource(R.string.label_speed)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            Surface(
                onClick = { onVideoMenuExpandedChange(true) },
                color = Color.Black.copy(alpha = 0.5f),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.semantics { contentDescription = qualityLabel },
            ) {
                Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Per user request: button shows only quality, codec only in dropdown
                    Text(text = currentVideoStream.quality, color = Color.White, style = MaterialTheme.typography.labelMedium)
                    IconArrowDropDown(tint = Color.White, modifier = Modifier.clearAndSetSemantics {})
                }
            }
            DropdownMenu(expanded = isVideoMenuExpanded, onDismissRequest = { onVideoMenuExpandedChange(false) }) {
                videoStreams.forEach { stream ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.video_quality_fps_codec, stream.quality, stream.fps, getVideoCodecName(stream.codec))) },
                        onClick = { onVideoStreamChange(stream); onVideoMenuExpandedChange(false) }
                    )
                }
            }
        }

        if (hasAudio) {
            if (languages.size > 1) {
                Box {
                    Surface(
                        onClick = { onLanguageMenuExpandedChange(true) },
                        color = Color.Black.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.semantics { contentDescription = languageLabel },
                    ) {
                        Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            val displayLabel = languageEntries.find { it.first == language }?.second ?: language
                            Text(
                                text = displayLabel,
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconArrowDropDown(tint = Color.White, modifier = Modifier.clearAndSetSemantics {})
                        }
                    }
                    DropdownMenu(expanded = isLanguageMenuExpanded, onDismissRequest = { onLanguageMenuExpandedChange(false) }) {
                        languageEntries.forEach { (code, display) ->
                            DropdownMenuItem(
                                text = { Text(display) },
                                onClick = { onLanguageChange(code); onLanguageMenuExpandedChange(false) }
                            )
                        }
                    }
                }
            }
        }

        if (subtitles.isNotEmpty()) {
            Box {
                Surface(
                    onClick = { onCaptionMenuExpandedChange(true) },
                    color = Color.Black.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.semantics { contentDescription = captionsLabel },
                ) {
                    Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = selectedSubtitle?.languageTag?.ifEmpty { stringResource(R.string.cc) } ?: stringResource(R.string.cc), color = Color.White, style = MaterialTheme.typography.labelMedium)
                        IconArrowDropDown(tint = Color.White, modifier = Modifier.clearAndSetSemantics {})
                    }
                }
                DropdownMenu(expanded = isCaptionMenuExpanded, onDismissRequest = { onCaptionMenuExpandedChange(false) }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.off)) },
                        onClick = { onSubtitleChange(null); onCaptionMenuExpandedChange(false) }
                    )
                    subtitles.forEach { sub ->
                        DropdownMenuItem(
                            text = { Text(sub.displayName) },
                            onClick = { onSubtitleChange(sub); onCaptionMenuExpandedChange(false) }
                        )
                    }
                }
            }
        }

        // Always visible, whether or not Cast is installed: an icon that appears only when
        // it would work is an icon nobody discovers.
        IconButton(onClick = onCastClick) {
            Box(Modifier.chipPillBackground(), contentAlignment = Alignment.Center) {
                if (isCasting) {
                    IconCastConnected(tint = Color.White, modifier = Modifier.size(20.dp))
                } else {
                    IconCast(tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }

        if (segments.isNotEmpty()) {
            IconButton(
                onClick = { onChapterMenuVisibleChange(true) },
                modifier = Modifier.semantics { contentDescription = chaptersLabel },
            ) {
                Box(Modifier.chipPillBackground(), contentAlignment = Alignment.Center) {
                    IconList(tint = Color.White, modifier = Modifier.size(20.dp).clearAndSetSemantics {})
                }
            }
        }

        Box {
            // Fixed minimum width keeps the anchor Box's bounds constant across "1x", "1.2x",
            // and "1.25x" so the attached DropdownMenu never shifts horizontally while stepping.
            Surface(
                onClick = { onSpeedMenuExpandedChange(true) },
                color = Color.Black.copy(alpha = 0.5f),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier
                    .widthIn(min = 80.dp)
                    .semantics { contentDescription = speedLabel },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.playback_tempo_value, formatTempo(playbackSpeed)),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        softWrap = false,
                    )
                    IconArrowDropDown(tint = Color.White, modifier = Modifier.clearAndSetSemantics {})
                }
            }
            DropdownMenu(expanded = isSpeedMenuExpanded, onDismissRequest = { onSpeedMenuExpandedChange(false) }) {
                val snappedSpeed = PlaybackSpeedPolicy.snap(playbackSpeed)
                val decreaseSpeedLabel = stringResource(R.string.cd_decrease_speed)
                val increaseSpeedLabel = stringResource(R.string.cd_increase_speed)
                // Fixed width prevents the popup from resizing and jumping vertically as the
                // formatted speed text switches between 1 and 2 decimal places (#1025).
                Column(modifier = Modifier.width(280.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.label_speed),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = stringResource(R.string.playback_tempo_value, formatTempo(snappedSpeed)),
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { onSpeedChange(PlaybackSpeedPolicy.step(snappedSpeed, -1)) },
                            enabled = snappedSpeed > PlaybackSpeedPolicy.MIN_SPEED,
                            modifier = Modifier.semantics { contentDescription = decreaseSpeedLabel },
                        ) {
                            IconRemove(modifier = Modifier.clearAndSetSemantics {})
                        }
                        Slider(
                            value = snappedSpeed,
                            onValueChange = { onSpeedChange(PlaybackSpeedPolicy.snap(it)) },
                            valueRange = PlaybackSpeedPolicy.MIN_SPEED..PlaybackSpeedPolicy.MAX_SPEED,
                            steps = PlaybackSpeedPolicy.SLIDER_STEPS,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onSpeedChange(PlaybackSpeedPolicy.step(snappedSpeed, +1)) },
                            enabled = snappedSpeed < PlaybackSpeedPolicy.MAX_SPEED,
                            modifier = Modifier.semantics { contentDescription = increaseSpeedLabel },
                        ) {
                            IconAdd(modifier = Modifier.clearAndSetSemantics {})
                        }
                    }
                    HorizontalDivider()
                    TextButton(
                        onClick = { onSpeedChange(PlaybackSpeedPolicy.DEFAULT_SPEED) },
                        modifier = Modifier.align(Alignment.End),
                    ) { Text(stringResource(R.string.reset)) }
                }
            }
        }
    }
}
