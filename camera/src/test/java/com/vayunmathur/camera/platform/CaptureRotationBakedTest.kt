package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The baked-pixel convention (AVIF, night/pano RGB outputs): the
 * upright copy the AVIF encoder consumes must rotate sensor pixels
 * upright and, for an unmirrored front frame, flip them after the
 * rotation — the pixel equivalent of the raw EXIF flip tags.
 */
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CaptureRotationBakedTest {

    /** 2x1 bitmap: left pixel red, right pixel blue. */
    private fun twoPixelBitmap(): Bitmap {
        val bitmap = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888)
        bitmap.setPixel(0, 0, Color.RED)
        bitmap.setPixel(1, 0, Color.BLUE)
        return bitmap
    }

    @Test fun quarterTurnSwapsDimensions() {
        val out = uprightCopy(twoPixelBitmap(), 90, 0)
        assertEquals(1, out.width)
        assertEquals(2, out.height)
    }

    @Test fun mirrorFlipsHorizontallyWithoutRotation() {
        val out = uprightCopy(twoPixelBitmap(), 0, 0, mirrored = true)
        assertEquals(Color.BLUE, out.getPixel(0, 0))
        assertEquals(Color.RED, out.getPixel(1, 0))
    }

    @Test fun unmirroredCopyKeepsPixelOrder() {
        val out = uprightCopy(twoPixelBitmap(), 0, 0)
        assertEquals(Color.RED, out.getPixel(0, 0))
        assertEquals(Color.BLUE, out.getPixel(1, 0))
    }
}
