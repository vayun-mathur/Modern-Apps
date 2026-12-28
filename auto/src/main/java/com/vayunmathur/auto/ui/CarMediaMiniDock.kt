package com.vayunmathur.auto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Persistent Coolwalk Mini Now Playing dock anchored to the bottom of
 * [CarMediaBrowsePane]: displays mini artwork, dynamic-accent progress stripe,
 * track title & artist, 1-tap expand to full Now Playing, and Play/Pause control.
 */
@Composable
fun CarMediaMiniDock(
    nowPlaying: NowPlayingInfo,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    val loaded =
        rememberLoadedCarArtwork(
            artworkData = nowPlaying.artworkData,
            artworkUri = nowPlaying.artworkUri,
            maxDimensionPx = 160,
            extractPalette = true,
        )
    val duration = nowPlaying.durationMs?.takeIf { it > 0L }
    val progress =
        if (duration != null) {
            (nowPlaying.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    val expandDesc = stringResource(R.string.car_media_expand_player)
    val playDesc = stringResource(if (nowPlaying.playing) R.string.car_media_pause else R.string.car_media_play)

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xFF1A1C1E),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(3.dp).background(palette.divider)) {
                if (progress > 0f) {
                    Spacer(
                        Modifier
                            .fillMaxWidth(progress)
                            .height(3.dp)
                            .background(loaded.accent),
                    )
                }
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier =
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button, onClick = onExpand)
                            .clearAndSetSemantics {
                                contentDescription = expandDesc
                                role = Role.Button
                            },
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CarArtworkImage(
                        artworkData = nowPlaying.artworkData,
                        artworkUri = nowPlaying.artworkUri,
                        shape = RoundedCornerShape(10.dp),
                        maxDimensionPx = 160,
                        placeholderIconSize = 24.dp,
                        modifier = Modifier.size(50.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text =
                                nowPlaying.title?.takeIf { it.isNotBlank() }
                                    ?: stringResource(R.string.car_media_nothing_playing),
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        nowPlaying.artist?.takeIf { it.isNotBlank() }?.let { artist ->
                            Text(
                                text = artist,
                                fontSize = 15.sp,
                                color = palette.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Surface(
                    onClick = onPlayPause,
                    shape = RoundedCornerShape(percent = 50),
                    color = loaded.accent,
                    modifier =
                        Modifier
                            .size(width = 76.dp, height = 52.dp)
                            .semantics {
                                contentDescription = playDesc
                                role = Role.Button
                            },
                ) {
                    Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                        if (nowPlaying.playing) {
                            IconPause(modifier = Modifier.size(28.dp), tint = loaded.onAccent)
                        } else {
                            IconPlay(modifier = Modifier.size(28.dp), tint = loaded.onAccent)
                        }
                    }
                }
            }
        }
    }
}
