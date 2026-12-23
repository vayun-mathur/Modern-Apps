package com.vayunmathur.auto.ui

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
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconApps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Nominal car-launcher dock icon diameter. */
val CarLauncherIconSize = 48.dp

/**
 * One car app's circular-cropped icon (`app_launcher_item` / `RailHotseatItemView`).
 *
 * Drawn with `Image(bitmap = ...)` rather than through the shared `Icon…()`
 * helpers, because an icon from `PackageManager` is an arbitrary `Drawable` —
 * adaptive, sometimes badged — and neither `ImageVector` nor `Painter` can
 * represent one. Rasterisation happens off the main thread the first time.
 * Until it resolves, and for an app whose icon fails to load, a circular
 * tonal placeholder draws so the grid and dock never reflow.
 */
@Composable
fun CarAppIcon(
    icon: Drawable?,
    label: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = label,
    size: Dp = CarLauncherIconSize,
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
        Box(
            modifier = circleModifier.background(palette.cardSurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            val glyphModifier =
                Modifier.size(size * 0.5f).let { base ->
                    if (contentDescription == null) base.clearAndSetSemantics {} else base
                }
            IconApps(
                modifier = glyphModifier,
                tint = palette.primaryText,
            )
        }
    }
}

private const val TAG = "MaAuto.CarAppIcon"
