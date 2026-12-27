package com.vayunmathur.photos.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RangeSlider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.VideoEditState
import com.vayunmathur.photos.domain.VideoCropAspect

/**
 * Single-surface bottom (or side) bar for Simple Video Edit mode:
 * Play/Pause + live timestamp readout, visual thumbnail strip / scrub bar +
 * dual-handle trim RangeSlider, and compact aspect/crop quick-chips.
 * Zero submenus or nested tabs.
 */
@Composable
internal fun SimpleEditVideoControls(
    state: VideoEditState,
    isPlaying: Boolean,
    positionMs: Long,
    selectedAspect: VideoCropAspect,
    thumbnails: List<Bitmap>,
    onTogglePlay: () -> Unit,
    onTrimCommit: (startMs: Long, endMs: Long) -> Unit,
    onSelectAspect: (VideoCropAspect) -> Unit,
    modifier: Modifier = Modifier,
    sidePanel: Boolean = false,
    topPaddingDp: Dp = 0.dp,
    bottomPaddingDp: Dp = 0.dp,
) {
    val duration = state.durationMs.coerceAtLeast(1L)
    val committedEnd = if (state.trimEndMs > 0L) state.trimEndMs else duration
    var trimRange by remember(state.durationMs) {
        mutableStateOf(state.trimStartMs.toFloat()..committedEnd.toFloat())
    }
    LaunchedEffect(state.trimStartMs, state.trimEndMs, state.durationMs) {
        val end = if (state.trimEndMs > 0L) state.trimEndMs else duration
        trimRange = state.trimStartMs.toFloat()..end.toFloat()
    }

    val startMs = trimRange.start.toLong()
    val endMs = trimRange.endInclusive.toLong()
    val clippedDurationMs = (endMs - startMs).coerceAtLeast(0L)
    val clampedPosMs = positionMs.coerceIn(startMs, endMs.coerceAtLeast(startMs))
    val elapsedInClipMs = (clampedPosMs - startMs).coerceAtLeast(0L)
    val playPauseDesc = stringResource(R.string.action_play_pause_video)

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xFF121212),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = bottomPaddingDp)
                .then(
                    if (sidePanel) {
                        Modifier.padding(top = topPaddingDp).verticalScroll(rememberScrollState())
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(
                    onClick = onTogglePlay,
                    modifier = Modifier.semantics { contentDescription = playPauseDesc },
                ) {
                    if (isPlaying) {
                        IconPause(tint = Color.White)
                    } else {
                        IconPlay(tint = Color.White)
                    }
                }
                Text(
                    text = "${formatVideoTime(elapsedInClipMs)} / ${formatVideoTime(clippedDurationMs)}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${formatVideoTime(startMs)} – ${formatVideoTime(endMs)}",
                    color = Color.LightGray,
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            VideoThumbnailTrimStrip(
                thumbnails = thumbnails,
                startFraction = (trimRange.start / duration.toFloat()).coerceIn(0f, 1f),
                endFraction = (trimRange.endInclusive / duration.toFloat()).coerceIn(0f, 1f),
                playheadFraction = (clampedPosMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f),
            )

            RangeSlider(
                value = trimRange,
                onValueChange = { trimRange = it },
                onValueChangeFinished = {
                    onTrimCommit(trimRange.start.toLong(), trimRange.endInclusive.toLong())
                },
                valueRange = 0f..duration.toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )

            VideoAspectChipsRow(
                selectedAspect = selectedAspect,
                onSelectAspect = onSelectAspect,
            )
        }
    }
}

@Composable
private fun VideoThumbnailTrimStrip(
    thumbnails: List<Bitmap>,
    startFraction: Float,
    endFraction: Float,
    playheadFraction: Float,
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(Color(0xFF242424)),
    ) {
        if (thumbnails.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxSize()) {
                thumbnails.forEach { frame ->
                    Image(
                        bitmap = frame.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val segments = 8
                val segW = size.width / segments
                for (i in 0 until segments) {
                    val shade = if (i % 2 == 0) Color(0xFF2C2C2C) else Color(0xFF222222)
                    drawRect(shade, topLeft = Offset(i * segW, 0f), size = Size(segW, size.height))
                }
            }
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val startX = startFraction * size.width
            val endX = endFraction.coerceAtLeast(startFraction) * size.width
            val scrim = Color.Black.copy(alpha = 0.65f)
            if (startX > 0f) {
                drawRect(scrim, topLeft = Offset.Zero, size = Size(startX, size.height))
            }
            if (endX < size.width) {
                drawRect(scrim, topLeft = Offset(endX, 0f), size = Size(size.width - endX, size.height))
            }
            val borderPx = 2.dp.toPx()
            drawRect(
                color = Color.White,
                topLeft = Offset(startX, borderPx / 2f),
                size = Size((endX - startX).coerceAtLeast(borderPx), size.height - borderPx),
                style = Stroke(width = borderPx),
            )
            val playheadX = (playheadFraction * size.width).coerceIn(startX, endX)
            drawLine(
                color = accent,
                start = Offset(playheadX, 0f),
                end = Offset(playheadX, size.height),
                strokeWidth = 3.dp.toPx(),
            )
        }
    }
}
