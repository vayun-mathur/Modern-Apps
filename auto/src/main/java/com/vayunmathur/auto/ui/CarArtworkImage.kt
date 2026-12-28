package com.vayunmathur.auto.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.domain.CarArtworkPalette
import com.vayunmathur.auto.platform.CarArtworkLoader
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconMusicNote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Decoded album/browse artwork bitmap together with its WCAG-safe dynamic accent palette. */
@Immutable
internal data class LoadedCarArtwork(
    val bitmap: ImageBitmap? = null,
    val accent: Color = Color(CarArtworkPalette.Default.accentArgb),
    val onAccent: Color = Color(CarArtworkPalette.Default.onAccentArgb),
    val scrimTint: Color = Color(CarArtworkPalette.Default.scrimTintArgb),
)

/**
 * Decodes album/browse artwork from either raw bytes or a local `content://` /
 * `android.resource://` URI via [CarArtworkLoader]'s bounded LRU cache off the main thread,
 * and computes its WCAG AA [CarArtworkPalette] accent colors when [extractPalette] is true.
 */
@Composable
internal fun rememberLoadedCarArtwork(
    artworkData: ByteArray?,
    artworkUri: String?,
    maxDimensionPx: Int = 384,
    extractPalette: Boolean = false,
): LoadedCarArtwork {
    val context = LocalContext.current
    val cacheKey = CarArtworkLoader.buildCacheKey(artworkData, artworkUri, maxDimensionPx)
    val loaded by produceState(initialValue = LoadedCarArtwork(), cacheKey, extractPalette) {
        if (cacheKey == null) {
            value = LoadedCarArtwork()
            return@produceState
        }
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = CarArtworkLoader.decodeBitmap(context, artworkData, artworkUri, maxDimensionPx)
                    val palette =
                        if (extractPalette && bmp != null) {
                            CarArtworkLoader.extractAccent(bmp, cacheKey)
                        } else {
                            CarArtworkPalette.Default
                        }
                    LoadedCarArtwork(
                        bitmap = bmp?.asImageBitmap(),
                        accent = Color(palette.accentArgb),
                        onAccent = Color(palette.onAccentArgb),
                        scrimTint = Color(palette.scrimTintArgb),
                    )
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                }.getOrDefault(LoadedCarArtwork())
            }
    }
    return loaded
}

/**
 * Rounded media artwork tile backed by [CarArtworkLoader] (supporting both byte arrays
 * and local `ContentResolver` URIs with LRU caching) and clean Coolwalk fallbacks.
 */
@Composable
fun CarArtworkImage(
    artworkData: ByteArray?,
    artworkUri: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    browsable: Boolean = false,
    maxDimensionPx: Int = 384,
    placeholderIconSize: Dp = 28.dp,
) {
    val palette = CoolwalkDarkPalette
    val loaded = rememberLoadedCarArtwork(artworkData, artworkUri, maxDimensionPx = maxDimensionPx)
    Box(
        modifier = modifier.clip(shape).background(palette.cardSurfaceElevated),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = loaded.bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (browsable) {
            IconFolder(modifier = Modifier.size(placeholderIconSize), tint = palette.secondaryText)
        } else {
            IconMusicNote(modifier = Modifier.size(placeholderIconSize), tint = palette.accent)
        }
    }
}
