package com.vayunmathur.camera.platform.still

import android.app.Application
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.DeadObjectException
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.camera.data.SafDocuments
import com.vayunmathur.camera.data.SaveTarget
import com.vayunmathur.camera.domain.StillDimensionParser
import com.vayunmathur.camera.domain.StillDimensions
import com.vayunmathur.camera.domain.StillFormat
import com.vayunmathur.camera.domain.still.CameraAspectRatio
import com.vayunmathur.camera.domain.still.CaptureCoordinates
import com.vayunmathur.camera.domain.still.CapturedStillMeta
import com.vayunmathur.camera.domain.still.ColorAdjustments
import com.vayunmathur.camera.domain.still.PixelOrientation
import com.vayunmathur.camera.domain.still.StillProcessingSpec
import com.vayunmathur.camera.domain.still.StillSourceTag
import com.vayunmathur.camera.platform.CameraViewModel
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class StillPipelineTest {
    private val appContext: Context = ApplicationProvider.getApplicationContext()
    private val treeUri: Uri =
        DocumentsContract.buildTreeDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Pictures/TestCam",
        )
    private val safDocUri: Uri =
        DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            "primary:Pictures/TestCam/IMG_test.jpg",
        )
    private val mediaStoreRowUri: Uri = Uri.parse("content://media/external/images/media/42")

    private fun testJpeg(
        width: Int = 32,
        height: Int = 24,
        color: Int = Color.BLUE,
    ): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun mockContextWithResolver(resolver: ContentResolver): Context =
        object : ContextWrapper(appContext) {
            override fun getContentResolver(): ContentResolver = resolver
        }

    @Test
    fun safRetryRecoversAfterNullPointerExceptionFromFrozenProvider() {
        val sleeps = mutableListOf<Long>()
        var attempts = 0
        val result =
            SafDocuments.createDocumentWithRetry(
                displayName = "IMG_frozen_npe.jpg",
                retryDelayMs = SafDocuments.FROZEN_PROVIDER_RETRY_DELAY_MS,
                sleepFn = { sleeps += it },
            ) {
                attempts++
                if (attempts == 1) throw NullPointerException("Attempt to invoke virtual method on null Bundle")
                safDocUri
            }
        assertEquals(safDocUri, result.uri)
        assertTrue(result.retriedAfterFrozenError)
        assertEquals(2, attempts)
        assertEquals(listOf(SafDocuments.FROZEN_PROVIDER_RETRY_DELAY_MS), sleeps)
    }

    @Test
    fun safRetryRecoversAfterDeadObjectOrFrozenBinderReply() {
        val errors: List<Throwable> =
            listOf(
                DeadObjectException("provider frozen"),
                RuntimeException("wrapped dead object", DeadObjectException()),
                RuntimeException("Binder transaction failed: BR_FROZEN_REPLY"),
            )
        for (error in errors) {
            val sleeps = mutableListOf<Long>()
            var attempts = 0
            val result =
                SafDocuments.createDocumentWithRetry(
                    displayName = "IMG_dead.jpg",
                    sleepFn = { sleeps += it },
                ) {
                    attempts++
                    if (attempts == 1) throw error
                    safDocUri
                }
            assertEquals(safDocUri, result.uri, "expected recovery for $error")
            assertTrue(result.retriedAfterFrozenError)
            assertEquals(2, attempts)
            assertEquals(listOf(150L), sleeps)
        }
    }

    @Test
    fun safRetryRecoversAfterNullUriReturn() {
        val sleeps = mutableListOf<Long>()
        var attempts = 0
        val result =
            SafDocuments.createDocumentWithRetry(
                displayName = "IMG_null_uri.jpg",
                sleepFn = { sleeps += it },
            ) {
                attempts++
                if (attempts == 1) null else safDocUri
            }
        assertEquals(safDocUri, result.uri)
        assertTrue(result.retriedAfterFrozenError)
        assertEquals(2, attempts)
        assertEquals(listOf(150L), sleeps)
    }

    @Test
    fun safRetryDoesNotRetryNonRetryableSecurityException() {
        val sleeps = mutableListOf<Long>()
        var attempts = 0
        val result =
            SafDocuments.createDocumentWithRetry(
                displayName = "IMG_denied.jpg",
                sleepFn = { sleeps += it },
            ) {
                attempts++
                throw SecurityException("Permission Denial")
            }
        assertNull(result.uri)
        assertFalse(result.retriedAfterFrozenError)
        assertEquals(1, attempts)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun safRetryExhaustedStopsAfterSingleRetry() {
        val sleeps = mutableListOf<Long>()
        var attempts = 0
        val result =
            SafDocuments.createDocumentWithRetry(
                displayName = "IMG_still_frozen.jpg",
                sleepFn = { sleeps += it },
            ) {
                attempts++
                throw NullPointerException("still frozen")
            }
        assertNull(result.uri)
        assertTrue(result.retriedAfterFrozenError)
        assertEquals(2, attempts)
        assertEquals(listOf(150L), sleeps)
    }

    @Test
    fun saveStillWritesToSafAndScansAfterFrozenProviderRetry() {
        val written = ByteArrayOutputStream()
        val resolver = Mockito.mock(ContentResolver::class.java)
        Mockito.`when`(resolver.openOutputStream(safDocUri)).thenReturn(written)
        val scanned = mutableListOf<Pair<Uri, Uri>>()
        val sleeps = mutableListOf<Long>()
        var attempts = 0
        val jpeg = testJpeg(40, 30)

        val saved =
            StillPipeline.saveStill(
                context = mockContextWithResolver(resolver),
                request =
                    StillSaveRequest(
                        displayName = "IMG_saf_retry.jpg",
                        bytes = jpeg,
                        mimeType = "image/jpeg",
                        target = SaveTarget.SafTree(treeUri),
                        timestampMs = FIXED_CAPTURE_TS_MS,
                        dimensions = StillDimensions(40, 30),
                    ),
                safDocCreator = { _, _, name, _ ->
                    SafDocuments.createDocumentWithRetry(name, sleepFn = { sleeps += it }) {
                        attempts++
                        if (attempts == 1) throw NullPointerException("frozen provider")
                        safDocUri
                    }
                },
                safScanner = { _, tree, doc -> scanned += tree to doc },
            )

        assertEquals(safDocUri, saved)
        assertEquals(2, attempts)
        assertEquals(listOf(150L), sleeps)
        assertTrue(written.toByteArray().contentEquals(jpeg))
        assertEquals(listOf(treeUri to safDocUri), scanned)
        Mockito.verify(resolver, Mockito.never()).insert(
            Mockito.any(Uri::class.java),
            Mockito.any(ContentValues::class.java),
        )
    }

    @Test
    fun saveStillFallsBackToMediaStoreWithDateTakenAndDimensionsWhenSafRetryFails() {
        val captor = ArgumentCaptor.forClass(ContentValues::class.java)
        val resolver = Mockito.mock(ContentResolver::class.java)
        Mockito
            .`when`(resolver.insert(Mockito.any(Uri::class.java), captor.capture()))
            .thenReturn(mediaStoreRowUri)
        Mockito
            .`when`(resolver.openOutputStream(mediaStoreRowUri))
            .thenAnswer { ByteArrayOutputStream() }
        val sleeps = mutableListOf<Long>()
        val scanned = mutableListOf<Pair<Uri, Uri>>()
        val jpeg = testJpeg(48, 36)

        val saved =
            StillPipeline.saveStill(
                context = mockContextWithResolver(resolver),
                request =
                    StillSaveRequest(
                        displayName = "IMG_fallback.jpg",
                        bytes = jpeg,
                        mimeType = "image/jpeg",
                        target = SaveTarget.SafTree(treeUri),
                        timestampMs = FIXED_CAPTURE_TS_MS,
                        dimensions = StillDimensions(48, 36),
                    ),
                safDocCreator = { _, _, name, _ ->
                    SafDocuments.createDocumentWithRetry(name, sleepFn = { sleeps += it }) {
                        throw DeadObjectException("still frozen")
                    }
                },
                safScanner = { _, tree, doc -> scanned += tree to doc },
            )

        assertEquals(mediaStoreRowUri, saved)
        assertEquals(listOf(150L), sleeps)
        assertTrue(scanned.isEmpty())
        assertEquals(48, captor.value.getAsInteger(MediaStore.MediaColumns.WIDTH))
        assertEquals(36, captor.value.getAsInteger(MediaStore.MediaColumns.HEIGHT))
        assertEquals(FIXED_CAPTURE_TS_MS, captor.value.getAsLong(MediaStore.Images.Media.DATE_TAKEN))
        assertEquals(jpeg.size.toLong(), captor.value.getAsLong(MediaStore.MediaColumns.SIZE))
    }

    @Test
    fun processStillPassThroughStampsOrientationOffsetAndFreshGps() {
        val vm = CameraViewModel(appContext.applicationContext as Application)
        val jpeg = testJpeg(40, 30)
        val meta =
            CapturedStillMeta(
                timestampMs = FIXED_CAPTURE_TS_MS,
                location = CaptureCoordinates(latitude = 37.4845, longitude = -122.1477),
                tag = StillSourceTag.JPEG,
            )
        val processed =
            StillPipeline.processStill(
                vm,
                StillProcessRequest(
                    sourceJpeg = jpeg,
                    orientation = PixelOrientation.Sensor(rotationDegrees = 90, mirrored = true),
                    spec =
                        StillProcessingSpec(
                            format = StillFormat.JPEG,
                            cropAspect = CameraAspectRatio.RATIO_4_3,
                        ),
                    meta = meta,
                ),
            )
        assertNotNull(processed)
        assertEquals(StillFormat.JPEG, processed.format)
        assertFalse(processed.orientationBaked)
        val exif = ExifInterface(ByteArrayInputStream(processed.bytes))
        assertEquals("5", exif.getAttribute(ExifInterface.TAG_ORIENTATION))
        assertNotNull(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertNotNull(exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL))
        assertEquals("2025:12:11", exif.getAttribute(ExifInterface.TAG_GPS_DATESTAMP))
    }

    @Test
    fun processStillDecodedBakesOrientationOnceAndCropsToTargetAspect() {
        val vm = CameraViewModel(appContext.applicationContext as Application)
        val jpeg = testJpeg(40, 30)
        val meta = CapturedStillMeta(timestampMs = FIXED_CAPTURE_TS_MS)
        val processed =
            StillPipeline.processStill(
                vm,
                StillProcessRequest(
                    sourceJpeg = jpeg,
                    orientation = PixelOrientation.Sensor(rotationDegrees = 90, mirrored = true),
                    spec =
                        StillProcessingSpec(
                            format = StillFormat.JPEG,
                            cropAspect = CameraAspectRatio.RATIO_1_1,
                            colorAdjustments = ColorAdjustments(warmth = 0.2f, shadows = 0f),
                        ),
                    meta = meta,
                ),
            )
        assertNotNull(processed)
        assertEquals(StillFormat.JPEG, processed.format)
        assertTrue(processed.orientationBaked)
        assertEquals(StillDimensions(30, 30), StillDimensionParser.jpeg(processed.bytes))
        val exif = ExifInterface(ByteArrayInputStream(processed.bytes))
        assertEquals(
            ExifInterface.ORIENTATION_NORMAL.toString(),
            exif.getAttribute(ExifInterface.TAG_ORIENTATION),
        )
        assertEquals("1", exif.getAttribute(ExifInterface.TAG_COLOR_SPACE))
    }

    @Test
    fun decodeSrgbBitmapReturnsSrgbColorSpace() {
        val jpeg = testJpeg(24, 16, Color.rgb(220, 80, 40))
        val decoded = StillPipeline.decodeSrgbBitmap(jpeg)
        assertNotNull(decoded)
        try {
            assertEquals(
                android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB),
                decoded.colorSpace,
            )
        } finally {
            decoded.recycle()
        }
    }

    @Test
    fun processStillUltraHdrAvifFallsBackToPassThroughJpegWithoutGainMap() {
        val vm = CameraViewModel(appContext.applicationContext as Application)
        val jpeg = testJpeg(40, 30)
        val processed =
            StillPipeline.processStill(
                vm,
                StillProcessRequest(
                    sourceJpeg = jpeg,
                    orientation = PixelOrientation.Sensor(rotationDegrees = 90, mirrored = false),
                    spec =
                        StillProcessingSpec(
                            format = StillFormat.AVIF,
                            cropAspect = CameraAspectRatio.RATIO_4_3,
                            isUltraHdrSource = true,
                        ),
                    meta =
                        CapturedStillMeta(
                            timestampMs = FIXED_CAPTURE_TS_MS,
                            tag = StillSourceTag.ULTRA_HDR_JPEG_R,
                        ),
                ),
            )
        assertNotNull(processed)
        assertEquals(StillFormat.JPEG, processed.format)
        assertFalse(processed.orientationBaked)
    }

    @Test
    fun processStillMotionPhotoCropsNonFourThreeStillAndPreservesTrailer() {
        val vm = CameraViewModel(appContext.applicationContext as Application)
        // Sensor-oriented 19.5:9 frame (234x108 ~ 2336x1080) at 90° portrait with Motion Photo + 4:3.
        val wideJpeg = testJpeg(234, 108)
        val fakeMp4 = byteArrayOf(0, 0, 0, 12, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 1, 2, 3, 4)
        val processed =
            StillPipeline.processStill(
                vm,
                StillProcessRequest(
                    sourceJpeg = wideJpeg,
                    orientation = PixelOrientation.Sensor(rotationDegrees = 90, mirrored = false),
                    spec =
                        StillProcessingSpec(
                            format = StillFormat.JPEG,
                            cropAspect = CameraAspectRatio.RATIO_4_3,
                            motionPhotoEnabled = true,
                        ),
                    meta = CapturedStillMeta(timestampMs = FIXED_CAPTURE_TS_MS),
                    motionMp4 = fakeMp4,
                ),
            )
        assertNotNull(processed)
        assertEquals(StillFormat.JPEG, processed.format)
        assertTrue(processed.orientationBaked)
        // Cropped upright to 3:4 (108x144) instead of remaining 108x234.
        assertEquals(StillDimensions(108, 144), StillDimensionParser.jpeg(processed.bytes))
        assertTrue(processed.bytes.copyOfRange(processed.bytes.size - fakeMp4.size, processed.bytes.size).contentEquals(fakeMp4))
    }

    @Test
    fun processStillMotionPhotoKeepsPassThroughForNativeFourThree() {
        val vm = CameraViewModel(appContext.applicationContext as Application)
        val nativeJpeg = testJpeg(40, 30)
        val fakeMp4 = byteArrayOf(0, 0, 0, 12, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 5, 6, 7, 8)
        val processed =
            StillPipeline.processStill(
                vm,
                StillProcessRequest(
                    sourceJpeg = nativeJpeg,
                    orientation = PixelOrientation.Sensor(rotationDegrees = 90, mirrored = false),
                    spec =
                        StillProcessingSpec(
                            format = StillFormat.JPEG,
                            cropAspect = CameraAspectRatio.RATIO_4_3,
                            motionPhotoEnabled = true,
                        ),
                    meta = CapturedStillMeta(timestampMs = FIXED_CAPTURE_TS_MS),
                    motionMp4 = fakeMp4,
                ),
            )
        assertNotNull(processed)
        assertEquals(StillFormat.JPEG, processed.format)
        assertFalse(processed.orientationBaked)
        assertEquals(StillDimensions(40, 30), StillDimensionParser.jpeg(processed.bytes))
        assertTrue(processed.bytes.copyOfRange(processed.bytes.size - fakeMp4.size, processed.bytes.size).contentEquals(fakeMp4))
    }

    @Test
    fun buildStillProcessingSpecPreservesCropAspectForMotionPhoto() {
        val vm = CameraViewModel(appContext.applicationContext as Application)
        val spec = vm.buildStillProcessingSpec(motionPhotoEnabled = true)
        assertEquals(CameraAspectRatio.RATIO_4_3, spec.cropAspect)
    }

    private companion object {
        // 2025-12-11T04:01:40Z (deterministic fixture timestamp).
        const val FIXED_CAPTURE_TS_MS = 1_765_425_700_000L
    }
}
