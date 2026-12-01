package com.vayunmathur.photos.util

import android.graphics.Bitmap
import android.graphics.Color
import com.vayunmathur.photos.data.BitmapReference
import com.vayunmathur.photos.data.EditDocument
import com.vayunmathur.photos.data.PixelLayer
import com.vayunmathur.photos.platform.LayerCompositor
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Regression: a layer clipped to the layer below it must render identically in
 * the cached preview and in the full composite, even when the clipped layer is
 * the active layer (the preview's below/rest split point).
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CompositorPreviewClipTest {

    private fun halfOpaqueBase(): Bitmap {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        for (y in 0 until 16) {
            for (x in 0 until 16) {
                bmp.setPixel(x, y, if (x < 8) Color.RED else Color.TRANSPARENT)
            }
        }
        return bmp
    }

    private fun solid(color: Int): Bitmap =
        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun clippedDoc(activeIndex: Int): EditDocument =
        EditDocument(canvasWidth = 16, canvasHeight = 16)
            .addLayer(PixelLayer(bitmapRef = BitmapReference(halfOpaqueBase()), name = "base"))
            .addLayer(
                PixelLayer(
                    bitmapRef = BitmapReference(solid(Color.BLUE)),
                    name = "clipped",
                    clipped = true,
                )
            )
            .copy(activeLayerIndex = activeIndex)

    @Test fun clippedActiveLayerPreviewMatchesComposite() {
        val doc = clippedDoc(activeIndex = 1)
        val compositor = LayerCompositor()
        val full = compositor.composite(doc)
        val preview = compositor.compositePreview(doc, 64)

        // Inside the clip base's opaque half the clipped layer shows.
        assertEquals(Color.BLUE, full.getPixel(4, 8))
        assertEquals(Color.BLUE, preview.getPixel(4, 8))
        // Outside it (transparent base) the clipped layer contributes nothing.
        assertEquals(Color.TRANSPARENT, full.getPixel(12, 8))
        assertEquals(full.getPixel(12, 8), preview.getPixel(12, 8))
    }

    @Test fun clippedChainAtActiveLayerPreviewMatchesComposite() {
        val doc = clippedDoc(activeIndex = 1)
            .addLayer(
                PixelLayer(
                    bitmapRef = BitmapReference(solid(Color.GREEN)),
                    name = "clipped-top",
                    clipped = true,
                )
            )
            .copy(activeLayerIndex = 1)
        val compositor = LayerCompositor()
        val full = compositor.composite(doc)
        val preview = compositor.compositePreview(doc, 64)

        assertEquals(full.getPixel(4, 8), preview.getPixel(4, 8))
        assertEquals(full.getPixel(12, 8), preview.getPixel(12, 8))
        assertEquals(Color.TRANSPARENT, preview.getPixel(12, 8))
    }
}
