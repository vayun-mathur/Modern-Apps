package com.vayunmathur.auto.ui

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconApps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Nominal car-launcher icon edge. Every tile and dock cell sizes around this. */
val CarLauncherIconSize = 48.dp

/**
 * One car app's icon.
 *
 * Drawn with `Image(bitmap = ...)` rather than through the shared `Icon…()`
 * helpers, because an icon from `PackageManager` is an arbitrary `Drawable` —
 * adaptive, sometimes badged — and neither `ImageVector` nor `Painter` can
 * represent one. Rasterisation happens off the main thread the first time.
 * Until it resolves, and for an app whose icon fails to load, a placeholder
 * draws so the grid never reflows.
 *
 * Pass [contentDescription] = `null` when a parent container already supplies
 * the accessible label (for example a grid tile with visible text or a dock
 * cell whose clickable surface carries the app name).
 */
@Composable
fun CarAppIcon(
    icon: Drawable?,
    label: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = label,
) {
    val density = LocalDensity.current
    val sizePx = with(density) { CarLauncherIconSize.roundToPx() }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, icon, sizePx) {
        val source = icon ?: return@produceState
        value =
            withContext(Dispatchers.IO.limitedParallelism(4)) {
                runCatching { source.toBitmap(sizePx, sizePx).asImageBitmap() }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        Log.dev(TAG, "could not rasterize car app icon for $label: ${err.message}")
                    }.getOrNull()
            }
    }
    val imageModifier = modifier.size(CarLauncherIconSize)
    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = imageModifier,
        )
    } else {
        IconApps(
            if (contentDescription == null) {
                imageModifier.clearAndSetSemantics {}
            } else {
                imageModifier
            },
        )
    }
}

private const val TAG = "MaAuto.CarAppIcon"
