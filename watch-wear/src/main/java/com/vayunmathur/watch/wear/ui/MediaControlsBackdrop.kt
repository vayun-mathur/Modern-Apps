package com.vayunmathur.watch.wear.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.wear.compose.material.MaterialTheme

private const val BACKDROP_PRIMARY_ALPHA = 0.16f
private const val ARTWORK_SCRIM_BASE_ALPHA = 0.54f
private const val ARTWORK_SCRIM_EDGE_ALPHA = 0.26f

internal const val MEDIA_ARTWORK_BACKDROP_TAG = "media_artwork_backdrop"

/**
 * Full-bleed background for Wear OS Now Playing: renders the blurred active-session
 * album art cropped edge-to-edge under a dark radial readability scrim, or falls
 * back to the subtle theme-tinted radial backdrop when no artwork is present.
 */
@Composable
fun MediaControlsBackdrop(
    artwork: Bitmap?,
    showArtwork: Boolean,
) {
    val activeArtwork = artwork?.takeIf { showArtwork && !it.isRecycled }
    val artworkImage = remember(activeArtwork) { activeArtwork?.asImageBitmap() }
    if (artworkImage != null) {
        val vignetteBrush =
            Brush.radialGradient(
                colors =
                    listOf(
                        Color.Transparent,
                        Color.Black.copy(alpha = ARTWORK_SCRIM_EDGE_ALPHA),
                    ),
            )
        Image(
            bitmap = artworkImage,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag(MEDIA_ARTWORK_BACKDROP_TAG),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = ARTWORK_SCRIM_BASE_ALPHA))
                    .background(vignetteBrush),
        )
    } else {
        val fallbackBrush =
            Brush.radialGradient(
                colors =
                    listOf(
                        MaterialTheme.colors.primary.copy(alpha = BACKDROP_PRIMARY_ALPHA),
                        Color.Transparent,
                    ),
            )
        Box(modifier = Modifier.fillMaxSize().background(fallbackBrush))
    }
}
