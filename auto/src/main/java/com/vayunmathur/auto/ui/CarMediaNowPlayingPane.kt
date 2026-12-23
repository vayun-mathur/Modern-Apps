package com.vayunmathur.auto.ui

import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarAppKind
import com.vayunmathur.auto.platform.CarAppRoles
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconSkipNext
import com.vayunmathur.library.ui.IconSkipPrevious
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Full-screen Coolwalk Now Playing pane inside [CarMediaAppScreen]
 * (matching `08_tidal.png` / `material_media_playback_view.xml`):
 * blurred & scrimmed album art backdrop, top bar with Back + circular app badge
 * + outlined Browse pill, 2-column split (title/artist/progress on left, `170dp`
 * rounded square artwork on right), and wide `#B3DCFF` pill Play/Pause FAB + Prev/Next.
 */
@Composable
fun CarMediaNowPlayingPane(
    appLabel: String,
    appIcon: Drawable?,
    nowPlaying: NowPlayingInfo?,
    onSwitchToBrowse: () -> Unit,
    callbacks: CarMediaAppCallbacks,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    val info = nowPlaying?.takeIf { it.shouldShowCard() }
    val artwork = rememberDecodedCarArtwork(info?.artworkData)
    val backLabel = stringResource(R.string.car_media_back)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val artSize = if (maxHeight < 370.dp) 144.dp else 170.dp
        if (artwork != null) {
            val artMod =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Modifier.fillMaxSize().blur(44.dp)
                } else {
                    Modifier.fillMaxSize()
                }
            Image(bitmap = artwork, contentDescription = null, contentScale = ContentScale.Crop, modifier = artMod)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0x99242220), Color(0xD91A1C1E)))),
            )
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            NowPlayingHeaderBar(appLabel, info?.displayIcon ?: appIcon, backLabel, onSwitchToBrowse)
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text =
                            info?.title?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.car_media_nothing_playing),
                        fontSize = 28.sp,
                        lineHeight = 34.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    info?.artist?.takeIf { it.isNotBlank() }?.let { artist ->
                        Text(
                            text = artist,
                            fontSize = 21.sp,
                            lineHeight = 26.sp,
                            color = Color(0xFFD4D7DA),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    NowPlayingProgressBlock(info = info)
                }
                Box(
                    modifier =
                        Modifier
                            .size(artSize)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.cardSurfaceElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artwork != null) {
                        Image(
                            bitmap = artwork,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        IconMusicNote(modifier = Modifier.size(64.dp), tint = palette.accent)
                    }
                }
            }
            NowPlayingTransportRow(info = info, callbacks = callbacks)
        }
    }
}

@Composable
private fun NowPlayingHeaderBar(
    appLabel: String,
    appIcon: Drawable?,
    backLabel: String,
    onSwitchToBrowse: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(56.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onSwitchToBrowse,
            shape = CircleShape,
            color = Color.Transparent,
            modifier =
                Modifier.size(48.dp).semantics {
                    contentDescription = backLabel
                    role = Role.Button
                },
        ) {
            Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                IconBack(modifier = Modifier.size(28.dp), tint = Color.White)
            }
        }
        CarAppIcon(
            icon = appIcon,
            label = appLabel,
            contentDescription = null,
            size = 40.dp,
            fallbackKind = CarAppKind.MEDIA_BROWSER,
        )
        Spacer(Modifier.weight(1f))
        Surface(
            onClick = onSwitchToBrowse,
            shape = RoundedCornerShape(percent = 50),
            color = Color(0x33000000),
            border = BorderStroke(1.5.dp, Color(0xFF9AA0A6)),
            modifier = Modifier.height(52.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconMusicNote(modifier = Modifier.size(22.dp), tint = Color.White)
                Text(
                    text = stringResource(R.string.car_media_browse),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun NowPlayingProgressBlock(info: NowPlayingInfo?) {
    val duration = info?.durationMs?.takeIf { it > 0L } ?: return
    val position = info.positionMs.coerceIn(0L, duration)
    val fraction = (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    val barShape = RoundedCornerShape(percent = 50)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(modifier = Modifier.weight(1f).height(20.dp), contentAlignment = Alignment.CenterStart) {
            val thumbOffset = (maxWidth - 4.dp).coerceAtLeast(0.dp) * fraction
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(barShape)
                    .background(Color(0x59FFFFFF)),
            ) {
                if (fraction > 0f) {
                    Spacer(
                        Modifier
                            .fillMaxWidth(fraction)
                            .height(4.dp)
                            .clip(barShape)
                            .background(MEDIA_PLAY_PILL_BG),
                    )
                }
            }
            Box(
                Modifier
                    .padding(start = thumbOffset)
                    .width(4.dp)
                    .height(20.dp)
                    .clip(barShape)
                    .background(MEDIA_PLAY_PILL_BG),
            )
        }
        Text(
            text = "${CarAppRoles.formatMediaTime(position)} / ${CarAppRoles.formatMediaTime(duration)}",
            fontSize = 18.sp,
            color = Color(0xFFE8EAED),
            maxLines = 1,
        )
    }
}

@Composable
private fun NowPlayingTransportRow(
    info: NowPlayingInfo?,
    callbacks: CarMediaAppCallbacks,
) {
    val isPlaying = info?.playing == true
    val prevEnabled = info?.hasPrevious == true
    val nextEnabled = info?.hasNext == true
    val playDesc = stringResource(if (isPlaying) R.string.car_media_pause else R.string.car_media_play)

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = callbacks.onPlayPause,
            shape = RoundedCornerShape(percent = 50),
            color = MEDIA_PLAY_PILL_BG,
            modifier =
                Modifier.size(width = 132.dp, height = 62.dp).semantics {
                    contentDescription = playDesc
                    role = Role.Button
                },
        ) {
            Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                if (isPlaying) {
                    IconPause(modifier = Modifier.size(34.dp), tint = MEDIA_PLAY_PILL_FG)
                } else {
                    IconPlay(modifier = Modifier.size(34.dp), tint = MEDIA_PLAY_PILL_FG)
                }
            }
        }
        NowPlayingIconButton(stringResource(R.string.car_media_previous), prevEnabled, callbacks.onPrevious) {
            IconSkipPrevious(
                modifier = Modifier.size(32.dp),
                tint = if (prevEnabled) Color.White else Color.White.copy(alpha = 0.36f),
            )
        }
        NowPlayingIconButton(stringResource(R.string.car_media_next), nextEnabled, callbacks.onNext) {
            IconSkipNext(
                modifier = Modifier.size(32.dp),
                tint = if (nextEnabled) Color.White else Color.White.copy(alpha = 0.36f),
            )
        }
    }
}

@Composable
private fun NowPlayingIconButton(
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = Color.Transparent,
        modifier =
            Modifier.size(56.dp).semantics {
                contentDescription = description
                role = Role.Button
            },
    ) {
        Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) { icon() }
    }
}

private val MEDIA_PLAY_PILL_BG = Color(0xFFB3DCFF)
private val MEDIA_PLAY_PILL_FG = Color(0xFF062E6F)
