package com.vayunmathur.launcher.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.launcher.domain.WearLauncherSpec
import com.vayunmathur.launcher.domain.shouldRenderMonochrome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val WEAR_ICON_CACHE_MAX_ENTRIES = 128

internal data class WearIconCacheKey(
    val packageName: String,
    val changeTick: Int,
    val iconPx: Int,
    val themedMono: Boolean,
)

internal val wearIconCache: LruCache<WearIconCacheKey, Pair<Bitmap, Int>> =
    LruCache(WEAR_ICON_CACHE_MAX_ENTRIES)

/** Loads an app icon bitmap, applying the monochrome themed transform when enabled. */
@Composable
internal fun rememberWearIcon(
    packageName: String,
    iconPx: Int,
    themedMono: Boolean,
    changeTick: Int = 0,
): Pair<Bitmap, Int>? {
    val context = LocalContext.current
    val surfaceArgb = MaterialTheme.colors.surface.toArgb()
    val onSurfaceArgb = MaterialTheme.colors.onSurface.toArgb()
    val cacheKey = WearIconCacheKey(packageName, changeTick, iconPx, themedMono)
    val cached = wearIconCache.get(cacheKey)
    val icon by produceState<Pair<Bitmap, Int>?>(
        initialValue = cached,
        packageName,
        changeTick,
        iconPx,
        themedMono,
    ) {
        val hit = wearIconCache.get(cacheKey)
        if (hit != null) {
            value = hit
            return@produceState
        }
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val drawable: Drawable = context.packageManager.getApplicationIcon(packageName)
                val mono = (drawable as? AdaptiveIconDrawable)
                    ?.takeIf { Build.VERSION.SDK_INT >= 33 }?.monochrome
                renderWearIconBitmap(
                    drawable = drawable,
                    mono = mono,
                    iconPx = iconPx,
                    themedMono = themedMono,
                    surfaceArgb = surfaceArgb,
                    onSurfaceArgb = onSurfaceArgb,
                )
            }.getOrNull()
        }
        if (loaded != null) {
            wearIconCache.put(cacheKey, loaded)
        }
        value = loaded
    }
    return cached ?: icon
}

/**
 * Renders [drawable] into a [iconPx] bitmap and cell background color.
 *
 * When [themedMono] is enabled:
 * - if [mono] is non-null (a true alpha-masked adaptive monochrome layer), tint it with [onSurfaceArgb];
 * - if [mono] is null, render the desaturated grayscale bitmap directly without `SRC_IN` tinting
 *   so opaque non-monochrome app icons do not collapse into solid circles.
 */
internal fun renderWearIconBitmap(
    drawable: Drawable,
    mono: Drawable?,
    iconPx: Int,
    themedMono: Boolean,
    surfaceArgb: Int,
    onSurfaceArgb: Int,
): Pair<Bitmap, Int> {
    val useMono = shouldRenderMonochrome(themedMono, mono != null, true)
    val hasTrueMonoLayer = useMono && mono != null
    val source = if (hasTrueMonoLayer) mono else drawable
    val rawBitmap = source.toBitmap(iconPx, iconPx)
    val cellColor = if (useMono) {
        surfaceArgb
    } else {
        val pixels = IntArray(rawBitmap.width * rawBitmap.height)
        rawBitmap.getPixels(pixels, 0, rawBitmap.width, 0, 0, rawBitmap.width, rawBitmap.height)
        WearLauncherSpec.dominantColorArgb(pixels, surfaceArgb)
    }
    val finalBitmap = when {
        hasTrueMonoLayer -> rawBitmap.toMonochrome().tinted(onSurfaceArgb)
        useMono -> rawBitmap.toMonochrome()
        else -> rawBitmap
    }
    return finalBitmap to cellColor
}

internal fun Bitmap.toMonochrome(): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val matrix = ColorMatrix().apply { setSaturation(0f) }
    Canvas(out).drawBitmap(this, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) })
    return out
}

private fun Bitmap.tinted(argb: Int): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val paint = Paint().apply {
        colorFilter = PorterDuffColorFilter(argb, PorterDuff.Mode.SRC_IN)
    }
    Canvas(out).drawBitmap(this, 0f, 0f, paint)
    return out
}
