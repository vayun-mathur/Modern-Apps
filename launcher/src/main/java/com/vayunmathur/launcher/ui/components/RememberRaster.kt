package com.vayunmathur.launcher.ui.components

import android.graphics.drawable.Drawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.core.graphics.drawable.toBitmap
import com.vayunmathur.launcher.domain.BoundedCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Process-wide raster memo: a package rebuild (or a tile leaving and re-entering
 * composition) must not re-rasterise art that is already decoded at the same size.
 * Keyed by the caller's stable [rememberRaster] cache key (package + version + kind)
 * plus the exact pixel size, so an app update or a different tile size never serves
 * a stale raster. Bounded: the TV grid holds at most 12 banners + 12 fallback icons.
 */
internal object TvRasterCache {
    val bitmaps = BoundedCache<String, ImageBitmap>(maxEntries = 48)
}

/**
 * Rasterises a drawable off-main at exactly [widthDp] x [heightDp] (the caller's
 * on-screen size, so no oversized decode is scaled down again at draw time); null
 * while loading or on failure (caller shows fallback). Pass a stable [cacheKey]
 * (e.g. package + versionCode + lastUpdateTime + art kind) to share the raster
 * across recompositions and rebuilds via [TvRasterCache]; without one the raster
 * is per-call-site only.
 */
@Composable
fun rememberRaster(drawable: Drawable, widthDp: Int, heightDp: Int, cacheKey: String? = null): ImageBitmap? {
    val density = LocalDensity.current.density
    val w = (widthDp * density).toInt().coerceAtLeast(1)
    val h = (heightDp * density).toInt().coerceAtLeast(1)
    val memoKey = cacheKey?.let { "$it@${w}x$h" }
    val cached = memoKey?.let { TvRasterCache.bitmaps.get(it) }
    val bitmap by produceState<ImageBitmap?>(initialValue = cached, drawable, w, h, memoKey) {
        val hit = memoKey?.let { TvRasterCache.bitmaps.get(it) }
        if (hit != null) {
            value = hit
            return@produceState
        }
        val decoded = withContext(Dispatchers.Default) {
            runCatching { drawable.toBitmap(width = w, height = h).asImageBitmap() }.getOrNull()
        }
        value = decoded
        if (decoded != null && memoKey != null) TvRasterCache.bitmaps.put(memoKey, decoded)
    }
    return bitmap
}
