package com.vayunmathur.auto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarAppRoles
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.Text

/**
 * Interactive scrubbable Coolwalk playback progress bar with elapsed and
 * remaining (`-m:ss`) timestamps for [CarMediaNowPlayingPane].
 */
@Composable
fun CarMediaScrubBar(
    info: NowPlayingInfo?,
    accentColor: Color,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = info?.durationMs?.takeIf { it > 0L } ?: return
    val baseFraction = (info.positionMs.coerceIn(0L, duration).toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(baseFraction) }
    val activeFraction = if (dragging) dragFraction else baseFraction
    val displayPosMs = (activeFraction * duration).toLong().coerceIn(0L, duration)
    val remainingMs = (duration - displayPosMs).coerceAtLeast(0L)
    val barShape = RoundedCornerShape(percent = 50)
    val seekLabel = stringResource(R.string.car_media_seek_bar)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .semantics { contentDescription = seekLabel }
                    .pointerInput(duration) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            onSeekTo((frac * duration).toLong())
                        }
                    }.pointerInput(duration) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                dragging = true
                                dragFraction = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            },
                            onHorizontalDrag = { change, _ ->
                                dragFraction =
                                    (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                onSeekTo((dragFraction * duration).toLong())
                                dragging = false
                            },
                            onDragCancel = { dragging = false },
                        )
                    },
            contentAlignment = Alignment.CenterStart,
        ) {
            val thumbSize = 18.dp
            val thumbOffset = (maxWidth - thumbSize).coerceAtLeast(0.dp) * activeFraction
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(barShape)
                    .background(Color(0x52FFFFFF)),
            ) {
                if (activeFraction > 0f) {
                    Spacer(
                        Modifier
                            .fillMaxWidth(activeFraction)
                            .height(6.dp)
                            .clip(barShape)
                            .background(accentColor),
                    )
                }
            }
            Box(
                Modifier
                    .padding(start = thumbOffset)
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(accentColor),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = CarAppRoles.formatMediaTime(displayPosMs),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFE8EAED),
                maxLines = 1,
            )
            Text(
                text = "-${CarAppRoles.formatMediaTime(remainingMs)}",
                fontSize = 16.sp,
                color = Color(0xFFBDC1C6),
                maxLines = 1,
            )
        }
    }
}
