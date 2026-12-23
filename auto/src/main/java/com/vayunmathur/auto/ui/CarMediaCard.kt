package com.vayunmathur.auto.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconSkipNext
import com.vayunmathur.library.ui.IconSkipPrevious
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Snapshot rendered by the Coolwalk dashboard media card (`frag_dash_media.xml`). */
@Immutable
data class CarMediaCardState(
    val nowPlaying: NowPlayingInfo?,
    val drivingRestricted: Boolean = false,
    val hasMediaApp: Boolean = false,
)

/** Callbacks invoked from the Coolwalk dashboard media card. */
@Immutable
data class CarMediaCardCallbacks(
    val onOpenMedia: () -> Unit,
    val onPlayPause: () -> Unit,
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
)

/**
 * Coolwalk dashboard media card (`frag_dash_media.xml` + `frag_dash_media_button_row.xml`):
 * full-bleed album art with dark scrim gradient (or tonal surface when absent),
 * `24dp` circular app source badge, track title & artist, `4dp` rounded progress
 * bar, and centered Previous / filled circular Play-Pause / Next buttons.
 */
@Composable
fun CarMediaCard(
    state: CarMediaCardState,
    callbacks: CarMediaCardCallbacks,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    val info = state.nowPlaying?.takeIf { it.shouldShowCard() }
    val artwork = rememberDecodedArtwork(info?.artworkData)
    val overArtwork = artwork != null
    val titleColor = if (overArtwork) Color.White else palette.primaryText
    val subtitleColor = if (overArtwork) Color(0xFFDADCE0) else palette.secondaryText
    val trackColor = if (overArtwork) Color(0x4DFFFFFF) else palette.progressTrack
    val fillColor = if (overArtwork) Color.White else palette.progressIndicator

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CarCardShape,
        color = palette.cardSurface,
    ) {
        Box(Modifier.fillMaxSize()) {
            if (artwork != null) {
                Image(
                    bitmap = artwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color(0x99000000), Color(0xEB000000)))),
                )
            }
            Column(
                modifier = Modifier.fillMaxSize().padding(14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                MediaCardHeader(
                    info = info,
                    hasMediaApp = state.hasMediaApp,
                    titleColor = titleColor,
                    subtitleColor = subtitleColor,
                    onClick = if (state.hasMediaApp) callbacks.onOpenMedia else callbacks.onPlayPause,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    mediaProgressFraction(info)?.let { fraction ->
                        MediaProgressBar(fraction = fraction, trackColor = trackColor, fillColor = fillColor)
                    }
                    if (!state.drivingRestricted) {
                        MediaTransportRow(info = info, overArtwork = overArtwork, callbacks = callbacks)
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberDecodedArtwork(bytes: ByteArray?): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, bytes) {
        if (bytes == null || bytes.isEmpty()) {
            value = null
            return@produceState
        }
        value =
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            }
    }
    return bitmap
}

@Composable
private fun MediaCardHeader(
    info: NowPlayingInfo?,
    hasMediaApp: Boolean,
    titleColor: Color,
    subtitleColor: Color,
    onClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            MediaSourceBadge(info = info, tint = subtitleColor)
        }
        val title = info?.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.car_media_nothing_playing)
        val subtitle =
            info?.artist?.takeIf { it.isNotBlank() }
                ?: if (info == null && hasMediaApp) stringResource(R.string.car_media_open) else null
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MediaSourceBadge(
    info: NowPlayingInfo?,
    tint: Color,
) {
    val palette = CoolwalkDarkPalette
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
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(SOURCE_BADGE_SIZE).clip(CircleShape),
        )
    } else {
        Surface(
            shape = CircleShape,
            color = palette.cardSurfaceElevated.copy(alpha = 0.72f),
            modifier = Modifier.size(SOURCE_BADGE_SIZE),
        ) {
            Box(contentAlignment = Alignment.Center) {
                IconMusicNote(modifier = Modifier.size(14.dp), tint = tint)
            }
        }
    }
}

@Composable
private fun MediaProgressBar(
    fraction: Float,
    trackColor: Color,
    fillColor: Color,
) {
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(MEDIA_PROGRESS_HEIGHT)
                .clip(shape)
                .background(trackColor),
    ) {
        if (fraction > 0f) {
            Spacer(
                modifier =
                    Modifier
                        .fillMaxWidth(fraction.coerceIn(0f, 1f))
                        .height(MEDIA_PROGRESS_HEIGHT)
                        .clip(shape)
                        .background(fillColor),
            )
        }
    }
}

@Composable
private fun MediaTransportRow(
    info: NowPlayingInfo?,
    overArtwork: Boolean,
    callbacks: CarMediaCardCallbacks,
) {
    val palette = CoolwalkDarkPalette
    val iconColor = if (overArtwork) Color.White else palette.primaryText
    val disabledColor = iconColor.copy(alpha = 0.36f)
    val playBg = if (overArtwork) Color.White else palette.accent
    val playFg = if (overArtwork) Color(0xFF1E1F20) else palette.onAccent
    val prevEnabled = info?.hasPrevious == true
    val nextEnabled = info?.hasNext == true
    val isPlaying = info?.playing == true
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MediaTransportButton(
            description = stringResource(R.string.car_media_previous),
            enabled = prevEnabled,
            containerColor = Color.Transparent,
            onClick = callbacks.onPrevious,
        ) {
            IconSkipPrevious(modifier = Modifier.size(26.dp), tint = if (prevEnabled) iconColor else disabledColor)
        }
        MediaTransportButton(
            description = stringResource(if (isPlaying) R.string.car_media_pause else R.string.car_media_play),
            enabled = true,
            containerColor = playBg,
            onClick = callbacks.onPlayPause,
        ) {
            if (isPlaying) {
                IconPause(modifier = Modifier.size(26.dp), tint = playFg)
            } else {
                IconPlay(modifier = Modifier.size(26.dp), tint = playFg)
            }
        }
        MediaTransportButton(
            description = stringResource(R.string.car_media_next),
            enabled = nextEnabled,
            containerColor = Color.Transparent,
            onClick = callbacks.onNext,
        ) {
            IconSkipNext(modifier = Modifier.size(26.dp), tint = if (nextEnabled) iconColor else disabledColor)
        }
    }
}

@Composable
private fun MediaTransportButton(
    description: String,
    enabled: Boolean,
    containerColor: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = containerColor,
        modifier =
            Modifier
                .size(48.dp)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                },
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) { icon() }
    }
}

private fun mediaProgressFraction(info: NowPlayingInfo?): Float? {
    val duration = info?.durationMs ?: return null
    if (duration <= 0L) return null
    return (info.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
}

private val SOURCE_BADGE_SIZE = 24.dp
private val MEDIA_PROGRESS_HEIGHT = 4.dp
