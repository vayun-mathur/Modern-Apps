package com.vayunmathur.auto.ui

import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.vayunmathur.auto.platform.CarAppKind
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconMusicNote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Nominal car-launcher dock icon diameter. */
val CarLauncherIconSize = 48.dp

/**
 * One car app's circular-cropped icon (`app_launcher_item` / `RailHotseatItemView`).
 *
 * Rasterizes arbitrary `PackageManager` `Drawable`s off the main thread; renders
 * a green Phone circle for [CarAppKind.BUILT_IN_PHONE], a music badge for
 * [CarAppKind.MEDIA_BROWSER], or a tonal placeholder while loading / absent.
 */
@Composable
fun CarAppIcon(
    icon: Drawable?,
    label: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = label,
    size: Dp = CarLauncherIconSize,
    fallbackKind: CarAppKind = CarAppKind.CAR_APP_SERVICE,
) {
    val palette = LocalCarPalette.current
    val density = LocalDensity.current
    val sizePx = with(density) { size.roundToPx().coerceAtLeast(1) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, icon, sizePx) {
        val source = icon ?: return@produceState
        value =
            withContext(Dispatchers.IO.limitedParallelism(4)) {
                runCatching {
                    val copy = source.constantState?.newDrawable()?.mutate() ?: source
                    synchronized(copy) {
                        copy.toBitmap(sizePx, sizePx).asImageBitmap()
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    Log.dev(TAG, "could not rasterize car app icon for $label: ${err.message}")
                }.getOrNull()
            }
    }
    val circleModifier = modifier.size(size).clip(CircleShape)
    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = circleModifier,
        )
    } else {
        val bg =
            when (fallbackKind) {
                CarAppKind.BUILT_IN_PHONE -> palette.callAnswer
                CarAppKind.MEDIA_BROWSER -> palette.accent
                CarAppKind.CAR_APP_SERVICE -> palette.cardSurfaceElevated
            }
        val fg =
            when (fallbackKind) {
                CarAppKind.BUILT_IN_PHONE -> palette.onCallAction
                CarAppKind.MEDIA_BROWSER -> palette.onAccent
                CarAppKind.CAR_APP_SERVICE -> palette.primaryText
            }
        Box(
            modifier = circleModifier.background(bg),
            contentAlignment = Alignment.Center,
        ) {
            val glyphModifier =
                Modifier.size(size * 0.5f).let { base ->
                    if (contentDescription == null) base.clearAndSetSemantics {} else base
                }
            when (fallbackKind) {
                CarAppKind.BUILT_IN_PHONE -> IconCall(modifier = glyphModifier, tint = fg)
                CarAppKind.MEDIA_BROWSER -> IconMusicNote(modifier = glyphModifier, tint = fg)
                CarAppKind.CAR_APP_SERVICE -> IconApps(modifier = glyphModifier, tint = fg)
            }
        }
    }
}

/** Decodes compressed album/media artwork bytes off the main thread. */
@Composable
internal fun rememberDecodedCarArtwork(bytes: ByteArray?): ImageBitmap? {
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

private const val TAG = "MaAuto.CarAppIcon"
