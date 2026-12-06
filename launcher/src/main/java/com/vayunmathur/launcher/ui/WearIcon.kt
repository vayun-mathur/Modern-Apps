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

/** Loads an app icon bitmap, applying the monochrome themed transform when enabled. */
@Composable
internal fun rememberWearIcon(
    packageName: String,
    iconPx: Int,
    themedMono: Boolean,
): Pair<Bitmap, Int>? {
    val context = LocalContext.current
    val surfaceArgb = MaterialTheme.colors.surface.toArgb()
    val onSurfaceArgb = MaterialTheme.colors.onSurface.toArgb()
    val icon by produceState<Pair<Bitmap, Int>?>(initialValue = null, packageName, iconPx, themedMono) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val drawable: Drawable = context.packageManager.getApplicationIcon(packageName)
                val mono = (drawable as? AdaptiveIconDrawable)
                    ?.takeIf { Build.VERSION.SDK_INT >= 33 }?.monochrome
                val useMono = shouldRenderMonochrome(themedMono, mono != null, true)
                val source = if (useMono && mono != null) mono else drawable
                var bitmap = source.toBitmap(iconPx, iconPx)
                if (useMono) bitmap = bitmap.toMonochrome()
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val cellColor = if (useMono) {
                    surfaceArgb
                } else {
                    WearLauncherSpec.dominantColorArgb(pixels, surfaceArgb)
                }
                (if (useMono) bitmap.tinted(onSurfaceArgb) else bitmap) to cellColor
            }.getOrNull()
        }
    }
    return icon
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
        colorFilter = android.graphics.PorterDuffColorFilter(argb, android.graphics.PorterDuff.Mode.SRC_IN)
    }
    Canvas(out).drawBitmap(this, 0f, 0f, paint)
    return out
}

