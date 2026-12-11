package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Capture-processing bitmap helpers: crop, upright copy, colour bake. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class CaptureProcessingMathTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun vm() = CameraViewModel(context.applicationContext as android.app.Application)

    private fun bitmap(w: Int, h: Int, color: Int = Color.RED): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test fun cropFullFrameReturnsSameBitmap() {
        val src = bitmap(20, 10)
        val out = with(vm()) { cropToRect(src, Rect(0, 0, 20, 10)) }
        assertTrue(out === src)
        assertTrue(!src.isRecycled)
    }

    @Test fun cropSubRectCropsAndRecyclesSource() {
        val src = bitmap(20, 10)
        val out = with(vm()) { cropToRect(src, Rect(5, 2, 15, 8)) }
        assertEquals(10, out.width); assertEquals(6, out.height)
        assertTrue(src.isRecycled)
    }

    @Test fun cropClampsOutOfBoundsRect() {
        val src = bitmap(20, 10)
        val out = with(vm()) { cropToRect(src, Rect(-5, -5, 100, 100)) }
        assertEquals(20, out.width); assertEquals(10, out.height)
    }

    @Test fun uprightCopyIdentityStillReturnsDistinctBitmap() {
        val src = bitmap(16, 16)
        val out = uprightCopy(src, 0, 0)
        assertTrue(out !== src)
        assertEquals(16, out.width)
    }

    @Test fun uprightCopyRotatesAndScales() {
        val src = bitmap(100, 50)
        val rotated = uprightCopy(src, 90, 0)
        assertEquals(50, rotated.width); assertEquals(100, rotated.height)
        val small = uprightCopy(src, 0, 25)
        assertEquals(25, small.width); assertEquals(13, small.height) // 50*0.25 rounds to 13 via createBitmap matrix
        val noUpscale = uprightCopy(src, 0, 500)
        assertEquals(100, noUpscale.width)
    }

    @Test fun applyColorAdjustmentsRecyclesAndPreservesSize() {
        val src = bitmap(12, 8, Color.rgb(100, 100, 100))
        val neutral = applyColorAdjustments(src, 0f, 0f, mirror = false)
        assertEquals(12, neutral.width); assertEquals(8, neutral.height)
        assertTrue(src.isRecycled)
        val px = neutral.getPixel(2, 2)
        assertEquals(100, Color.red(px)); assertEquals(100, Color.green(px))
        val warmSrc = bitmap(12, 8, Color.rgb(100, 100, 100))
        val warm = applyColorAdjustments(warmSrc, 1f, 0f, mirror = true)
        // Warmth tilts red up and blue down relative to neutral grey.
        assertTrue(Color.red(warm.getPixel(2, 2)) > Color.blue(warm.getPixel(2, 2)))
    }

    @Test fun orientationStringMapping() {
        val m = Class.forName("com.vayunmathur.camera.platform.CameraCaptureProcessingKt")
            .getDeclaredMethod("orientationString", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }
        fun o(deg: Int, mir: Boolean) = m.invoke(null, deg, mir) as String
        // ExifInterface orientation constants as strings; mirrored flips horizontally.
        assertEquals(androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL.toString(), o(0, false))
        assertEquals(androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString(), o(90, false))
        assertEquals(androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180.toString(), o(180, false))
        assertEquals(androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270.toString(), o(270, false))
        // Mirrored pixels invert the rotation (FLIP∘ROTATE(θ)∘FLIP = ROTATE(−θ)).
        assertEquals(androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL.toString(), o(0, true))
        assertEquals(androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270.toString(), o(90, true))
        assertEquals(androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString(), o(270, true))
        assertEquals(androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180.toString(), o(180, true))
        assertNotNull(o(45, false)) // non-right-angle falls back to a defined orientation
    }

    @Test fun rawStillOrientationMapping() {
        // Raw sensor pixels, no mirror: plain rotations (unchanged behaviour).
        assertEquals("1", rawStillOrientationString(0, false))
        assertEquals("6", rawStillOrientationString(90, false))
        assertEquals("3", rawStillOrientationString(180, false))
        assertEquals("8", rawStillOrientationString(270, false))
        // Mirrored front shot: the tag must carry rotate-then-flip, not ROTATE(-θ) —
        // the pure inverted rotation displayed portrait selfies upside down (#932).
        assertEquals("2", rawStillOrientationString(0, true)) // FLIP_HORIZONTAL
        assertEquals("5", rawStillOrientationString(90, true)) // TRANSPOSE
        assertEquals("4", rawStillOrientationString(180, true)) // FLIP_VERTICAL
        assertEquals("7", rawStillOrientationString(270, true)) // TRANSVERSE
    }

    @Test fun stampStillBytesWritesRawOrientation() {
        val viewModel = vm()
        val src = bitmap(20, 10, Color.rgb(200, 30, 30))
        val baos = java.io.ByteArrayOutputStream()
        src.compress(Bitmap.CompressFormat.JPEG, 90, baos)
        fun stampedOrientation(deg: Int, mirrored: Boolean): String? {
            val stamped = with(viewModel) { stampStillBytes(baos.toByteArray(), deg, mirrored) }
            return androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(stamped))
                .getAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION)
        }
        // Mirrored portrait selfies must not come out upside down (#932).
        assertEquals("5", stampedOrientation(90, true))
        assertEquals("7", stampedOrientation(270, true))
        assertEquals("2", stampedOrientation(0, true))
        assertEquals("6", stampedOrientation(90, false))
    }

    @Test fun stampStillBytesWritesOffsetTimeAndRefreshesStaleGpsTimestamp() {
        val viewModel = vm()
        viewModel.locationEnabledMutable.value = true
        // Simulate a stale cached GPS fix from 2023-11-14 so we prove
        // stampStillBytes never writes a hours/days-old GPSDateStamp that
        // shifts MediaStore DATE_TAKEN into the past.
        val staleLoc = android.location.Location(android.location.LocationManager.GPS_PROVIDER).apply {
            latitude = 37.4845
            longitude = -122.1477
            time = 1_700_000_000_000L
        }
        val lm = context.getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager
        org.robolectric.Shadows.shadowOf(lm).setLastKnownLocation(
            android.location.LocationManager.GPS_PROVIDER,
            staleLoc,
        )
        viewModel.lastLocation = staleLoc

        val src = bitmap(20, 10, Color.rgb(50, 100, 150))
        val baos = java.io.ByteArrayOutputStream()
        src.compress(Bitmap.CompressFormat.JPEG, 90, baos)
        val stamped = with(viewModel) { stampStillBytes(baos.toByteArray(), 90, false) }
        val exif = androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(stamped))

        val offset = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
        assertNotNull(offset)
        assertTrue(Regex("^[+-]\\d{2}:\\d{2}$").matches(offset), "unexpected offset: $offset")
        assertEquals(offset, exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_OFFSET_TIME))
        assertEquals(offset, exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_OFFSET_TIME_DIGITIZED))
        assertNotNull(exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL))
        // The GPS date must reflect capture time, never the 2023 stale fix.
        val gpsDate = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_GPS_DATESTAMP)
        assertNotNull(gpsDate)
        assertTrue(gpsDate != "2023:11:14", "stale GPS date leaked into EXIF: $gpsDate")
        // Original cached Location object must not be mutated.
        assertEquals(1_700_000_000_000L, staleLoc.time)
    }

    @Test fun extractGainMapGrayBytesReadsAlpha8WithoutZeroing() {
        val alphaBmp = Bitmap.createBitmap(2, 2, Bitmap.Config.ALPHA_8)
        val src = byteArrayOf(10, 80, 160.toByte(), 250.toByte())
        alphaBmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(src))
        val extracted = extractGainMapGrayBytes(alphaBmp)
        alphaBmp.recycle()
        assertNotNull(extracted)
        assertTrue(src.contentEquals(extracted))
    }
}
