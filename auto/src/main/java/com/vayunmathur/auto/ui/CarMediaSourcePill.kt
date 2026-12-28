package com.vayunmathur.auto.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Crisp translucent app source pill (circular app badge + optional app name) for [CarMediaCard]. */
@Composable
fun CarMediaSourcePill(
    info: NowPlayingInfo?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val sizePx = with(LocalDensity.current) { SOURCE_BADGE_SIZE.roundToPx().coerceAtLeast(1) }
    val badgeBitmap by produceState<ImageBitmap?>(initialValue = null, info?.displayIcon, sizePx) {
        val drawable = info?.displayIcon ?: return@produceState
        value =
            withContext(Dispatchers.IO) {
                runCatching { drawable.toBitmap(sizePx, sizePx).asImageBitmap() }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            }
    }
    val bmp = badgeBitmap
    val appLabel = info?.appLabel?.takeIf { it.isNotBlank() }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(percent = 50),
        color = Color(0x80121416),
    ) {
        Row(
            modifier =
                Modifier.padding(
                    start = 4.dp,
                    end = if (appLabel != null) 10.dp else 4.dp,
                    top = 4.dp,
                    bottom = 4.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(SOURCE_BADGE_SIZE).clip(CircleShape),
                )
            } else {
                Surface(shape = CircleShape, color = Color(0xFF1A1B1C), modifier = Modifier.size(SOURCE_BADGE_SIZE)) {
                    Box(contentAlignment = Alignment.Center) {
                        IconMusicNote(modifier = Modifier.size(14.dp), tint = tint)
                    }
                }
            }
            if (appLabel != null) {
                Text(
                    text = appLabel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFFE8EAED),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val SOURCE_BADGE_SIZE = 24.dp
