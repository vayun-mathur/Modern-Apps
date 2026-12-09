package com.vayunmathur.launcher.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WearIconTest {

    private val resources
        get() = ApplicationProvider.getApplicationContext<android.content.Context>().resources

    @Before
    fun clearCache() {
        wearIconCache.evictAll()
    }

    @Test
    fun `themed mode without monochrome layer preserves grayscale contrast instead of solid white`() {
        val src = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        for (y in 0 until 4) {
            for (x in 0 until 4) {
                src.setPixel(x, y, if (x < 2) Color.rgb(20, 40, 200) else Color.rgb(240, 220, 40))
            }
        }
        val surface = Color.rgb(0x20, 0x21, 0x24)
        val onSurface = Color.WHITE
        val (out, cellColor) = renderWearIconBitmap(
            drawable = BitmapDrawable(resources, src),
            mono = null,
            iconPx = 4,
            themedMono = true,
            surfaceArgb = surface,
            onSurfaceArgb = onSurface,
        )
        assertEquals(surface, cellColor)
        val darkPixel = out.getPixel(0, 0)
        val brightPixel = out.getPixel(3, 0)
        // Desaturated grayscale: R == G == B for both pixels.
        assertEquals(Color.red(darkPixel), Color.green(darkPixel))
        assertEquals(Color.green(darkPixel), Color.blue(darkPixel))
        assertEquals(Color.red(brightPixel), Color.green(brightPixel))
        assertEquals(Color.green(brightPixel), Color.blue(brightPixel))
        // Crucially, NOT collapsed into a solid-white circle!
        assertNotEquals(onSurface, darkPixel)
        assertNotEquals(darkPixel, brightPixel)
    }

    @Test
    fun `themed mode with true monochrome layer tints opaque pixels and keeps transparency`() {
        val colorBitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        val monoBitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.TRANSPARENT)
            setPixel(1, 1, Color.BLACK)
        }
        val surface = Color.rgb(0x20, 0x21, 0x24)
        val onSurface = Color.rgb(0xE8, 0xEA, 0xED)
        val (out, cellColor) = renderWearIconBitmap(
            drawable = BitmapDrawable(resources, colorBitmap),
            mono = BitmapDrawable(resources, monoBitmap),
            iconPx = 4,
            themedMono = true,
            surfaceArgb = surface,
            onSurfaceArgb = onSurface,
        )
        assertEquals(surface, cellColor)
        assertEquals(onSurface, out.getPixel(1, 1))
        assertEquals(0, Color.alpha(out.getPixel(0, 0)))
    }

    @Test
    fun `non-themed mode keeps original colors and extracts dominant cell color`() {
        val src = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(0x10, 0x80, 0x40))
        }
        val surface = Color.rgb(0x20, 0x21, 0x24)
        val (out, cellColor) = renderWearIconBitmap(
            drawable = BitmapDrawable(resources, src),
            mono = null,
            iconPx = 4,
            themedMono = false,
            surfaceArgb = surface,
            onSurfaceArgb = Color.WHITE,
        )
        assertEquals(Color.rgb(0x10, 0x80, 0x40), cellColor)
        assertEquals(Color.rgb(0x10, 0x80, 0x40), out.getPixel(2, 2))
    }

    @Test
    fun `icon cache hits on identical key and invalidates on changeTick bump`() {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val entry = bmp to Color.BLACK
        val keyTick0 = WearIconCacheKey("com.example.app", changeTick = 0, iconPx = 48, themedMono = false)
        val keyTick1 = WearIconCacheKey("com.example.app", changeTick = 1, iconPx = 48, themedMono = false)
        wearIconCache.put(keyTick0, entry)
        assertSame(entry, wearIconCache.get(keyTick0))
        assertNull(wearIconCache.get(keyTick1))
        assertNotNull(wearIconCache.get(keyTick0))
    }
}
