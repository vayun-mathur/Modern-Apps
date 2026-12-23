package com.vayunmathur.youpipe.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.youpipe.R

/**
 * Stateless mini-player bar docked above the bottom navigation bar while a video
 * continues playing in the background, mirroring Music's `NowPlayingBar`.
 * Tapping the bar reopens the full [VideoPage]; controls toggle play/pause or
 * stop and dismiss background playback.
 */
@OptIn(UnstableApi::class)
@Composable
fun YouPipeNowPlayingBar(
    title: String,
    author: String,
    thumbnailUrl: String,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    player: Player? = null,
    videoAspectRatio: Float = 16f / 9f,
) {
    val inspectMode = LocalInspectionMode.current
    val openLabel = stringResource(R.string.cd_open_video_player)
    val playPauseLabel = stringResource(
        if (isPlaying) R.string.cd_mini_player_pause else R.string.cd_mini_player_play,
    )
    val closeLabel = stringResource(R.string.cd_close_mini_player)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClickLabel = openLabel, onClick = onOpen)
            .then(if (inspectMode) Modifier.semantics { contentDescription = openLabel } else Modifier),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val safeAspect = videoAspectRatio.takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
            val thumbMod = Modifier
                .height(44.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(if (!inspectMode && player != null) Color.Black else MaterialTheme.colorScheme.surfaceVariant)
            Box(thumbMod) {
                if (!inspectMode && thumbnailUrl.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(thumbnailUrl)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!inspectMode && player != null) {
                    val surfaceModifier = if (safeAspect > 16f / 9f) {
                        Modifier.fillMaxWidth().aspectRatio(safeAspect)
                    } else {
                        Modifier.fillMaxHeight().aspectRatio(safeAspect)
                    }
                    PlayerSurface(
                        player = player,
                        surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
                        modifier = surfaceModifier.align(Alignment.Center),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier.semantics { contentDescription = playPauseLabel },
            ) {
                if (isPlaying) {
                    IconPause(modifier = Modifier.clearAndSetSemantics {})
                } else {
                    IconPlay(modifier = Modifier.clearAndSetSemantics {})
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.semantics { contentDescription = closeLabel },
            ) {
                IconClose(modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
}
