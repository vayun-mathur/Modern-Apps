package com.vayunmathur.auto.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconSkipNext
import com.vayunmathur.library.ui.IconSkipPrevious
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
 * Coolwalk dashboard media card matching `01_dashboard_night.png`, `02_dashboard_day.png`,
 * and `frag_dash_media.xml`: full-bleed album art with dark gradient scrim (or always-dark
 * tonal surface when absent), top-left `24dp` circular app source icon badge, bottom-anchored
 * title/subtitle, `4dp` rounded progress bar, and wide pill Play-Pause + Prev/Next controls.
 */
@Composable
fun CarMediaCard(
    state: CarMediaCardState,
    callbacks: CarMediaCardCallbacks,
    modifier: Modifier = Modifier,
) {
    val info = state.nowPlaying?.takeIf { it.shouldShowCard() }
    val artwork = rememberDecodedCarArtwork(info?.artworkData)
    val overArtwork = artwork != null
    val subtitleColor = Color(0xFFDADCE0)
    val trackColor = if (overArtwork) Color(0x52FFFFFF) else Color(0xFF6B6E6D)

    Surface(modifier = modifier.fillMaxWidth(), shape = CarCardShape, color = MEDIA_CARD_IDLE_BG) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < COMPACT_MEDIA_CARD_HEIGHT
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
                        .background(Brush.verticalGradient(listOf(Color(0x59000000), Color(0xE8000000)))),
                )
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(MEDIA_CARD_IDLE_TOP, MEDIA_CARD_IDLE_BOTTOM))),
                )
            }
            Column(
                modifier = Modifier.fillMaxSize().padding(if (compact) 12.dp else 16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                MediaSourceBadge(info = info, tint = subtitleColor)
                Column(verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
                    MediaCardTitleBlock(
                        info = info,
                        hasMediaApp = state.hasMediaApp,
                        compact = compact,
                        subtitleColor = subtitleColor,
                        onClick = if (state.hasMediaApp) callbacks.onOpenMedia else callbacks.onPlayPause,
                    )
                    MediaProgressBar(
                        fraction = mediaProgressFraction(info) ?: 0f,
                        trackColor = trackColor,
                        fillColor = Color(0xFFE8EAED),
                    )
                    if (!state.drivingRestricted) {
                        MediaTransportRow(
                            info = info,
                            overArtwork = overArtwork,
                            compact = compact,
                            callbacks = callbacks,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaCardTitleBlock(
    info: NowPlayingInfo?,
    hasMediaApp: Boolean,
    compact: Boolean,
    subtitleColor: Color,
    onClick: () -> Unit,
) {
    val title = info?.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.car_media_nothing_playing)
    val subtitle =
        info?.artist?.takeIf { it.isNotBlank() }
            ?: if (info == null && hasMediaApp) stringResource(R.string.car_media_open) else null
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            fontSize = if (compact) 18.sp else 25.sp,
            lineHeight = if (compact) 22.sp else 30.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                fontSize = if (compact) 14.sp else 19.sp,
                lineHeight = if (compact) 18.sp else 24.sp,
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
        Surface(shape = CircleShape, color = Color(0xFF1A1B1C), modifier = Modifier.size(SOURCE_BADGE_SIZE)) {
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
        Modifier
            .fillMaxWidth()
            .height(MEDIA_PROGRESS_HEIGHT)
            .clip(shape)
            .background(trackColor),
    ) {
        if (fraction > 0f) {
            Spacer(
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
    compact: Boolean,
    callbacks: CarMediaCardCallbacks,
) {
    val palette = CoolwalkDarkPalette
    val disabledColor = Color.White.copy(alpha = 0.42f)
    val playBg =
        when {
            overArtwork -> Color.White
            info != null -> palette.accent
            else -> Color(0xFF616463)
        }
    val playFg =
        when {
            overArtwork -> Color(0xFF1E1F20)
            info != null -> palette.onAccent
            else -> Color(0xFF2B2D2C)
        }
    val prevEnabled = info?.hasPrevious == true
    val nextEnabled = info?.hasNext == true
    val isPlaying = info?.playing == true
    val sideSize = if (compact) 44.dp else 52.dp
    val iconSize = if (compact) 24.dp else 28.dp
    val playDesc = stringResource(if (isPlaying) R.string.car_media_pause else R.string.car_media_play)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = callbacks.onPlayPause,
            shape = RoundedCornerShape(percent = 50),
            color = playBg,
            modifier =
                Modifier
                    .size(width = if (compact) 84.dp else 112.dp, height = if (compact) 44.dp else 56.dp)
                    .semantics {
                        contentDescription = playDesc
                        role = Role.Button
                    },
        ) {
            Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                if (isPlaying) {
                    IconPause(modifier = Modifier.size(iconSize), tint = playFg)
                } else {
                    IconPlay(modifier = Modifier.size(iconSize), tint = playFg)
                }
            }
        }
        MediaTransportButton(stringResource(R.string.car_media_previous), prevEnabled, sideSize, callbacks.onPrevious) {
            IconSkipPrevious(modifier = Modifier.size(iconSize), tint = if (prevEnabled) Color.White else disabledColor)
        }
        MediaTransportButton(stringResource(R.string.car_media_next), nextEnabled, sideSize, callbacks.onNext) {
            IconSkipNext(modifier = Modifier.size(iconSize), tint = if (nextEnabled) Color.White else disabledColor)
        }
    }
}

@Composable
private fun MediaTransportButton(
    description: String,
    enabled: Boolean,
    size: Dp,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = Color.Transparent,
        modifier =
            Modifier.size(size).semantics {
                contentDescription = description
                role = Role.Button
            },
    ) {
        Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) { icon() }
    }
}

private fun mediaProgressFraction(info: NowPlayingInfo?): Float? {
    val duration = info?.durationMs ?: return null
    return if (duration <= 0L) null else (info.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
}

private val COMPACT_MEDIA_CARD_HEIGHT = 240.dp
private val SOURCE_BADGE_SIZE = 24.dp
private val MEDIA_PROGRESS_HEIGHT = 4.dp
private val MEDIA_CARD_IDLE_BG = Color(0xFF474948)
private val MEDIA_CARD_IDLE_TOP = Color(0xFF4C4E4D)
private val MEDIA_CARD_IDLE_BOTTOM = Color(0xFF424443)
