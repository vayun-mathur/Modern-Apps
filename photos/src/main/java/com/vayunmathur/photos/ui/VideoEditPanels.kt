package com.vayunmathur.photos.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconContentCut
import com.vayunmathur.library.ui.IconCrop
import com.vayunmathur.library.ui.IconFastForward
import com.vayunmathur.library.ui.IconFlip
import com.vayunmathur.library.ui.IconRotateLeft
import com.vayunmathur.library.ui.IconRotateRight
import com.vayunmathur.library.ui.IconTune
import com.vayunmathur.library.ui.IconVolumeOff
import com.vayunmathur.library.ui.IconVolumeUp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.RangeSlider
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.VideoEditState
import com.vayunmathur.photos.data.VideoFilterPreset
import com.vayunmathur.photos.data.VideoTool
import com.vayunmathur.photos.domain.VideoCropAspect
import com.vayunmathur.photos.platform.VideoEditViewModel

@OptIn(UnstableApi::class)
@Composable
internal fun ToolPanel(
    vm: VideoEditViewModel,
    state: VideoEditState,
    tool: VideoTool,
    modifier: Modifier = Modifier.heightIn(max = 280.dp),
    videoAspectRatio: Float = 16f / 9f,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF121212))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        when (tool) {
            VideoTool.Trim -> TrimPanel(vm, state)
            VideoTool.CropRotate -> CropRotatePanel(vm, state, videoAspectRatio)
            VideoTool.Speed -> SpeedAndExportPanel(vm, state)
            VideoTool.Audio -> AudioPanel(vm, state)
            VideoTool.Filters -> FiltersPanel(vm, state)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun TrimPanel(vm: VideoEditViewModel, state: VideoEditState) {
    val duration = state.durationMs.coerceAtLeast(1L)
    val committedEnd = if (state.trimEndMs > 0L) state.trimEndMs else duration
    var range by remember(state.durationMs) {
        mutableStateOf(state.trimStartMs.toFloat()..committedEnd.toFloat())
    }
    LaunchedEffect(state.trimStartMs, state.trimEndMs, state.durationMs) {
        val end = if (state.trimEndMs > 0L) state.trimEndMs else duration
        range = state.trimStartMs.toFloat()..end.toFloat()
    }
    Text(stringResource(R.string.video_trim), color = Color.White, style = MaterialTheme.typography.titleSmall)
    RangeSlider(
        value = range,
        onValueChange = { range = it },
        onValueChangeFinished = { vm.setTrim(range.start.toLong(), range.endInclusive.toLong()) },
        valueRange = 0f..duration.toFloat(),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatVideoTime(range.start.toLong()), color = Color.White, style = MaterialTheme.typography.labelMedium)
        Text(
            formatVideoTime(range.endInclusive.toLong()),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
        )
    }
    Spacer(Modifier.height(8.dp))
    TrimNudgeControls(
        startMs = range.start.toLong(),
        endMs = range.endInclusive.toLong(),
        enabled = state.durationMs > 0L,
        onNudgeStart = { vm.nudgeTrimStart(it) },
        onNudgeEnd = { vm.nudgeTrimEnd(it) },
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun CropRotatePanel(vm: VideoEditViewModel, state: VideoEditState, videoAspectRatio: Float) {
    var selectedAspect by remember { mutableStateOf(VideoCropAspect.Free) }
    Text(stringResource(R.string.tool_crop_rotate), color = Color.White, style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { vm.rotateLeft() }) { IconRotateLeft(tint = Color.White) }
        IconButton(onClick = { vm.rotateRight() }) { IconRotateRight(tint = Color.White) }
        IconButton(onClick = { vm.toggleFlip() }) {
            IconFlip(tint = if (state.flipHorizontal) MaterialTheme.colorScheme.primary else Color.White)
        }
        Spacer(Modifier.weight(1f))
        TextButton(
            onClick = {
                selectedAspect = VideoCropAspect.Free
                vm.clearCrop()
            },
        ) { Text(stringResource(R.string.reset)) }
    }
    Spacer(Modifier.height(6.dp))
    VideoAspectChipsRow(
        selectedAspect = selectedAspect,
        onSelectAspect = { aspect ->
            selectedAspect = aspect
            vm.applyCropAspect(aspect, videoAspectRatio)
        },
    )
    Spacer(Modifier.height(6.dp))
    Text(
        stringResource(R.string.video_crop_hint),
        color = Color.LightGray,
        style = MaterialTheme.typography.labelSmall,
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun AudioPanel(vm: VideoEditViewModel, state: VideoEditState) {
    Text(stringResource(R.string.video_audio), color = Color.White, style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(8.dp))
    FilledTonalButton(onClick = { vm.setMuted(!state.muted) }) {
        if (state.muted) IconVolumeOff() else IconVolumeUp()
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (state.muted) R.string.video_muted else R.string.video_audio_on))
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun FiltersPanel(vm: VideoEditViewModel, state: VideoEditState) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VideoFilterPreset.entries.forEach { preset ->
            val selected = state.filterPreset == preset
            if (selected) {
                Button(onClick = { vm.setFilterPreset(preset) }) {
                    Text(presetLabel(preset), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                OutlinedButton(onClick = { vm.setFilterPreset(preset) }) {
                    Text(presetLabel(preset), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    LabeledSlider(stringResource(R.string.adj_brightness), state.brightness) { vm.setBrightness(it) }
    LabeledSlider(stringResource(R.string.adj_contrast), state.contrast) { vm.setContrast(it) }
    LabeledSlider(stringResource(R.string.adj_saturation), state.saturation) { vm.setSaturation(it) }
}

@Composable
private fun LabeledSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = -1f..1f,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun presetLabel(preset: VideoFilterPreset): String = when (preset) {
    VideoFilterPreset.None -> stringResource(R.string.video_filter_none)
    VideoFilterPreset.Mono -> stringResource(R.string.video_filter_mono)
    VideoFilterPreset.Warm -> stringResource(R.string.video_filter_warm)
    VideoFilterPreset.Cool -> stringResource(R.string.video_filter_cool)
    VideoFilterPreset.Vivid -> stringResource(R.string.video_filter_vivid)
}

@Composable
internal fun ToolTabs(selected: VideoTool, onSelect: (VideoTool) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(Color(0xFF1E1E1E))
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        ToolTab(VideoTool.Trim, selected, onSelect, stringResource(R.string.video_trim), Modifier.weight(1f)) {
            IconContentCut(tint = it)
        }
        ToolTab(VideoTool.CropRotate, selected, onSelect, stringResource(R.string.tool_cat_transform), Modifier.weight(1f)) {
            IconCrop(tint = it)
        }
        ToolTab(VideoTool.Speed, selected, onSelect, stringResource(R.string.video_speed), Modifier.weight(1f)) {
            IconFastForward(tint = it)
        }
        ToolTab(VideoTool.Audio, selected, onSelect, stringResource(R.string.video_audio), Modifier.weight(1f)) {
            IconVolumeUp(tint = it)
        }
        ToolTab(VideoTool.Filters, selected, onSelect, stringResource(R.string.tool_filters), Modifier.weight(1f)) {
            IconTune(tint = it)
        }
    }
}

@Composable
private fun ToolTab(
    tool: VideoTool,
    selected: VideoTool,
    onSelect: (VideoTool) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit,
) {
    val tint = if (tool == selected) MaterialTheme.colorScheme.primary else Color.White
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .selectable(
                selected = tool == selected,
                role = Role.Tab,
                onClick = { onSelect(tool) },
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        icon(tint)
        Text(
            label,
            color = tint,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
