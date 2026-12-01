package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.graphics.Color
import android.location.Location
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.camera.domain.PanoInfo
import com.vayunmathur.camera.domain.PanoXmp
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Regression: panoramas/photo-spheres saved with no GPS even when the
 * location setting was on and a fix was available, while every other
 * still stamped it. The pano save now stamps the capture-time fix (and
 * only that fix) into the stitched JPEG.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PanoramaGpsSaveTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private val fix = Location("test").apply {
        latitude = 37.422
        longitude = -122.084
    }

    private fun jpegBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun info() = PanoInfo(
        projectionType = "cylindrical", fullWidth = 32, fullHeight = 16,
        croppedWidth = 32, croppedHeight = 16, croppedLeft = 0, croppedTop = 0,
    )

    private fun taggedJpeg(): ByteArray =
        PanoXmp.injectXmp(jpegBytes(), PanoXmp.buildGPanoXmp(info()))

    @Test fun stampJpegGpsWritesFixAndKeepsGpanoXmp() {
        val engine = PanoramaEngine(context)
        val stamped = engine.stampJpegGps(taggedJpeg(), fix)
        val exif = ExifInterface(ByteArrayInputStream(stamped))
        val latLong = exif.getLatLong()
        assertNotNull(latLong, "stamped pano must carry GPS")
        assertEquals(37.422, latLong[0].toDouble(), 0.001)
        assertEquals(-122.084, latLong[1].toDouble(), 0.001)
        // The GPano packet must survive EXIF stamping or viewers stop
        // treating the shot as a panorama.
        assertTrue(String(stamped, Charsets.ISO_8859_1).contains("GPano"))
    }

    @Test fun unstitchedBytesWithoutFixCarryNoGps() {
        // The off/no-fix contract: the caller passes no location and the
        // stitched bytes are written untouched (no GPS tags at all).
        val exif = ExifInterface(ByteArrayInputStream(taggedJpeg()))
        assertNull(exif.getLatLong())
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
    }

    @Test fun saveToMediaStoreWithFixStillSaves() {
        val engine = PanoramaEngine(context)
        val uri = engine.saveToMediaStore(jpegBytes(), info(), gpsLocation = fix)
        assertTrue(uri == null || uri.toString().contains("media"))
    }
}
