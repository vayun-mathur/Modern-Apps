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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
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
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconQueueMusic
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Full-screen Coolwalk Now Playing pane inside [CarMediaAppScreen]:
 * blurred + dynamically album-tinted backdrop, crisp `180dp`–`200dp` rounded
 * artwork with subtle border elevation, title + explicit badge + artist + album,
 * interactive scrubbable elapsed/remaining progress bar, toggleable Up Next Queue
 * panel, and dynamic-accent transport controls + custom actions.
 */
@Composable
fun CarMediaNowPlayingPane(
    appLabel: String,
    appIcon: Drawable?,
    nowPlaying: NowPlayingInfo?,
    onSwitchToBrowse: () -> Unit,
    callbacks: CarMediaAppCallbacks,
    modifier: Modifier = Modifier,
    initialShowQueue: Boolean = false,
) {
    val palette = CoolwalkDarkPalette
    val info = nowPlaying?.takeIf { it.shouldShowCard() }
    val loaded =
        rememberLoadedCarArtwork(
            artworkData = info?.artworkData,
            artworkUri = info?.artworkUri,
            maxDimensionPx = 512,
            extractPalette = true,
        )
    val backLabel = stringResource(R.string.car_media_back)
    var showQueue by remember(info?.packageName, initialShowQueue) { mutableStateOf(initialShowQueue) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val artSize = if (maxHeight < 420.dp) 180.dp else 200.dp
        val bmp = loaded.bitmap
        if (bmp != null) {
            val artMod =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Modifier.fillMaxSize().blur(48.dp)
                } else {
                    Modifier.fillMaxSize()
                }
            Image(bitmap = bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = artMod)
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            loaded.scrimTint.copy(alpha = 0.72f),
                            Color(0xE6141618),
                        ),
                    ),
                ),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color(0xFF282B2E), Color(0xFF17191B))),
                ),
            )
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            NowPlayingHeaderBar(
                appLabel = appLabel.ifBlank { info?.appLabel.orEmpty() },
                appIcon = info?.displayIcon ?: appIcon,
                backLabel = backLabel,
                showQueue = showQueue,
                hasQueue = info?.queue?.isNotEmpty() == true,
                accentColor = loaded.accent,
                onAccentColor = loaded.onAccent,
                onToggleQueue = { showQueue = !showQueue },
                onSwitchToBrowse = onSwitchToBrowse,
            )
            if (showQueue) {
                CarMediaQueuePanel(
                    queue = info?.queue.orEmpty(),
                    accentColor = loaded.accent,
                    onAccentColor = loaded.onAccent,
                    onSelectIndex = { idx ->
                        callbacks.onPlayQueueIndex(idx)
                        showQueue = false
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(26.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text =
                                    info?.title?.takeIf { it.isNotBlank() }
                                        ?: stringResource(R.string.car_media_nothing_playing),
                                fontSize = 29.sp,
                                lineHeight = 35.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (info?.isExplicit == true) CarExplicitBadge()
                        }
                        info?.artist?.takeIf { it.isNotBlank() }?.let { artist ->
                            Text(
                                text = artist,
                                fontSize = 21.sp,
                                lineHeight = 26.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFFE0E3E7),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val album =
                            info?.albumTitle?.takeIf {
                                it.isNotBlank() && it != info.title && it != info.artist
                            }
                        if (album != null) {
                            Text(
                                text = album,
                                fontSize = 17.sp,
                                color = Color(0xFFB3B8BE),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        CarMediaScrubBar(
                            info = info,
                            accentColor = loaded.accent,
                            onSeekTo = callbacks.onSeekTo,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.cardSurfaceElevated,
                        border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                        shadowElevation = 10.dp,
                        modifier = Modifier.size(artSize),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                IconMusicNote(modifier = Modifier.size(64.dp), tint = loaded.accent)
                            }
                        }
                    }
                }
            }
            CarMediaTransportBar(
                info = info,
                accentColor = loaded.accent,
                onAccentColor = loaded.onAccent,
                callbacks = callbacks,
            )
        }
    }
}

@Composable
private fun NowPlayingHeaderBar(
    appLabel: String,
    appIcon: Drawable?,
    backLabel: String,
    showQueue: Boolean,
    hasQueue: Boolean,
    accentColor: Color,
    onAccentColor: Color,
    onToggleQueue: () -> Unit,
    onSwitchToBrowse: () -> Unit,
) {
    val queueDesc = stringResource(R.string.car_media_queue_toggle)
    Row(
        modifier = Modifier.fillMaxWidth().height(56.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onSwitchToBrowse,
            shape = CircleShape,
            color = Color(0x2BFFFFFF),
            modifier =
                Modifier.size(52.dp).semantics {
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
        if (appLabel.isNotBlank()) {
            Text(
                text = appLabel,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFE8EAED),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.weight(1f))
        if (hasQueue || showQueue) {
            Surface(
                onClick = onToggleQueue,
                shape = RoundedCornerShape(percent = 50),
                color = if (showQueue) accentColor else Color(0x33000000),
                border = if (showQueue) null else BorderStroke(1.5.dp, Color(0xFF9AA0A6)),
                modifier =
                    Modifier.height(52.dp).semantics {
                        contentDescription = queueDesc
                        role = Role.Button
                    },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tint = if (showQueue) onAccentColor else Color.White
                    IconQueueMusic(modifier = Modifier.size(22.dp), tint = tint)
                    Text(
                        text = stringResource(R.string.car_media_up_next),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        color = tint,
                        maxLines = 1,
                    )
                }
            }
        }
        Surface(
            onClick = onSwitchToBrowse,
            shape = RoundedCornerShape(percent = 50),
            color = Color(0x33000000),
            border = BorderStroke(1.5.dp, Color(0xFF9AA0A6)),
            modifier = Modifier.height(52.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconMusicNote(modifier = Modifier.size(22.dp), tint = Color.White)
                Text(
                    text = stringResource(R.string.car_media_browse),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}
