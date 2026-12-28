package com.vayunmathur.auto.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarMediaItem
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Rich Coolwalk square album-art card used in grid browse sections of
 * [CarMediaBrowsePane] (for TIDAL, Spotify, Apple Music, YouTube Music, MA Music):
 * `12dp` rounded cover art, optional play overlay badge on playable items,
 * explicit `E` badge, downloaded badge, and 2-line title/subtitle hierarchy.
 */
@Composable
fun CarMediaBrowseGridCard(
    item: CarMediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF2B2D2F),
        border = BorderStroke(1.dp, Color(0x1FFFFFFF)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp)),
            ) {
                CarArtworkImage(
                    artworkData = item.artworkData,
                    artworkUri = item.artworkUri,
                    shape = RoundedCornerShape(12.dp),
                    browsable = item.browsable,
                    maxDimensionPx = 320,
                    placeholderIconSize = 40.dp,
                    modifier = Modifier.fillMaxSize(),
                )
                if (item.playable && !item.browsable) {
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color(0xD9000000)),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconPlay(modifier = Modifier.size(22.dp), tint = Color.White)
                    }
                }
                if (item.isDownloaded) {
                    val downloadedLabel = stringResource(R.string.car_media_downloaded)
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(0xCC000000))
                                .clearAndSetSemantics { contentDescription = downloadedLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        IconDownload(modifier = Modifier.size(16.dp), tint = palette.accent)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.title,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.isExplicit) {
                        CarExplicitBadge()
                    }
                }
                item.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                    Text(
                        text = sub,
                        fontSize = 14.sp,
                        color = palette.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Compact high-contrast `E` badge marking explicit media items. */
@Composable
internal fun CarExplicitBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        color = Color(0xFF45484B),
    ) {
        Text(
            text = stringResource(R.string.car_media_explicit_badge),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFE8EAED),
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}
