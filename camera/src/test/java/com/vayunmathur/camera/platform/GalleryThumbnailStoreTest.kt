package com.vayunmathur.camera.platform

import android.app.Application
import android.content.ContentResolver
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import android.util.Size
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.camera.data.MediaStoreSaver
import com.vayunmathur.camera.data.setLastCaptureUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression suite for #1054: startup crash (`IllegalArgumentException` from Android's
 * `ExternalStorageProvider` wrapping `FileNotFoundException` when a SAF last-captured photo was
 * deleted outside the app), privacy-safe 96x96 thumbnail caching, stale URI cleanup, and sibling
 * SAF `ContentResolver` guards.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class GalleryThumbnailStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val safPhotoUri: Uri =
        (
            "content://com.android.externalstorage.documents/" +
                "tree/primary%3AImages%2FCamera/document/" +
                "primary%3AImages%2FCamera%2FIMG_20261230_120000_000.jpg"
        ).toUri()

    private val safVideoUri: Uri =
        (
            "content://com.android.externalstorage.documents/" +
                "tree/primary%3AImages%2FCamera/document/" +
                "primary%3AImages%2FCamera%2FVID_20261230_120000_000.mp4"
        ).toUri()

    private fun grapheneOsMissingSafError(): IllegalArgumentException =
        IllegalArgumentException(
            "Failed to determine if primary:Images/Camera/IMG_20261230_120000_000.jpg " +
                "is child of primary:Images/Camera: java.io.FileNotFoundException: " +
                "Missing file for primary:Images/Camera/IMG_20261230_120000_000.jpg",
        )

    private fun sampleJpegBytes(
        width: Int = 240,
        height: Int = 160,
    ): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        return try {
            ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.toByteArray()
            }
        } finally {
            bmp.recycle()
        }
    }

    private fun existingRowCursor(name: String = "IMG_20261230_120000_000.jpg"): MatrixCursor =
        MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(name)) }

    private fun emptyRowCursor(): MatrixCursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))

    /**
     * Application wrapper delegating to Robolectric's base application while injecting a controlled
     * [ContentResolver] and isolated [cacheDir] for end-to-end [CameraViewModel] thumbnail tests.
     */
    private fun viewModelWithResolver(
        resolver: ContentResolver,
        cacheDir: File,
    ): CameraViewModel {
        val base = ApplicationProvider.getApplicationContext<Application>()
        val wrapped =
            object : Application() {
                init {
                    attachBaseContext(base)
                }

                override fun getContentResolver(): ContentResolver = resolver

                override fun getCacheDir(): File = cacheDir
            }
        return CameraViewModel(wrapped)
    }

    @Test
    fun loadThumbnailHandlesGrapheneOsMissingSafIllegalArgumentExceptionWithoutCrash() {
        val cacheDir = tempFolder.newFolder("cache-load-thumb-iae")
        GalleryThumbnailStore.cacheFromBytes(cacheDir, safPhotoUri, sampleJpegBytes())
        assertTrue(GalleryThumbnailStore.thumbFile(cacheDir).isFile)
        assertTrue(GalleryThumbnailStore.keyFile(cacheDir).isFile)

        // Query returns null (UNKNOWN), then loadThumbnail throws the exact #1054 GrapheneOS error.
        val resolver = Mockito.mock(ContentResolver::class.java)
        Mockito
            .`when`(
                resolver.loadThumbnail(
                    Mockito.eq(safPhotoUri),
                    Mockito.any(Size::class.java),
                    Mockito.nullable(CancellationSignal::class.java),
                ),
            ).thenThrow(grapheneOsMissingSafError())

        val result = GalleryThumbnailStore.load(resolver, cacheDir, safPhotoUri)
        assertEquals(GalleryThumbnailResult.Stale, result)
        assertFalse(GalleryThumbnailStore.thumbFile(cacheDir).exists())
        assertFalse(GalleryThumbnailStore.keyFile(cacheDir).exists())
    }

    @Test
    fun streamFallbackHandlesGrapheneOsMissingSafIllegalArgumentExceptionWithoutCrash() {
        val cacheDir = tempFolder.newFolder("cache-stream-iae")
        GalleryThumbnailStore.cacheFromBytes(cacheDir, safPhotoUri, sampleJpegBytes())

        val resolver = Mockito.mock(ContentResolver::class.java)
        Mockito
            .`when`(
                resolver.loadThumbnail(
                    Mockito.eq(safPhotoUri),
                    Mockito.any(Size::class.java),
                    Mockito.nullable(CancellationSignal::class.java),
                ),
            ).thenThrow(IOException("SAF thumbnails unsupported"))
        Mockito.`when`(resolver.getType(safPhotoUri)).thenReturn("image/jpeg")
        Mockito.`when`(resolver.openInputStream(safPhotoUri)).thenThrow(grapheneOsMissingSafError())

        val result = GalleryThumbnailStore.load(resolver, cacheDir, safPhotoUri)
        assertEquals(GalleryThumbnailResult.Stale, result)
        assertFalse(GalleryThumbnailStore.thumbFile(cacheDir).exists())
        assertFalse(GalleryThumbnailStore.keyFile(cacheDir).exists())
    }

    @Test
    fun viewModelLoadThumbnailClearsStaleLastCaptureUriAndDeletesCacheOnMissingSafFile() =
        runBlocking {
            val cacheDir = tempFolder.newFolder("cache-vm-stale")
            GalleryThumbnailStore.cacheFromBytes(cacheDir, safPhotoUri, sampleJpegBytes())
            assertTrue(GalleryThumbnailStore.thumbFile(cacheDir).isFile)

            val resolver = Mockito.mock(ContentResolver::class.java)
            Mockito
                .`when`(
                    resolver.query(
                        Mockito.eq(safPhotoUri),
                        Mockito.any(),
                        Mockito.isNull(),
                        Mockito.isNull(),
                        Mockito.isNull(),
                    ),
                ).thenThrow(grapheneOsMissingSafError())

            val vm = viewModelWithResolver(resolver, cacheDir)
            vm.setLastCaptureUri(safPhotoUri)
            assertEquals(safPhotoUri, vm.lastCaptureUri.value)

            val loaded = vm.loadThumbnail(safPhotoUri, ioDispatcher = Dispatchers.Unconfined)
            assertNull(loaded)
            assertNull(vm.lastCaptureUri.value)
            assertNull(vm.galleryThumbnail.value)
            assertFalse(GalleryThumbnailStore.thumbFile(cacheDir).exists())
            assertFalse(GalleryThumbnailStore.keyFile(cacheDir).exists())

            // Drain main looper so the DataStore clear coroutine completes and verify persisted value.
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("", vm.ds.getString("camera_last_capture") ?: "")
        }

    @Test
    fun validPhotoCachesAndServes96PxThumbnailWithoutRedecodingAndEvictsWhenFileDisappears() {
        val cacheDir = tempFolder.newFolder("cache-roundtrip")
        val jpeg = sampleJpegBytes(width = 320, height = 200)

        // Capture-time cache write shrinks the image to <=96px on its long edge.
        GalleryThumbnailStore.cacheFromBytes(cacheDir, safPhotoUri, jpeg)
        assertTrue(GalleryThumbnailStore.thumbFile(cacheDir).isFile)
        assertEquals(safPhotoUri.toString(), GalleryThumbnailStore.keyFile(cacheDir).readText())

        // Startup with existing file: lightweight query confirms existence, cached thumb served
        // without ever invoking loadThumbnail or openInputStream.
        val existingResolver = Mockito.mock(ContentResolver::class.java)
        Mockito
            .`when`(
                existingResolver.query(
                    Mockito.eq(safPhotoUri),
                    Mockito.any(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                ),
            ).thenAnswer { existingRowCursor() }

        val hit = GalleryThumbnailStore.load(existingResolver, cacheDir, safPhotoUri)
        val loaded = assertIs<GalleryThumbnailResult.Loaded>(hit)
        assertTrue(loaded.bitmap.width in 1..GALLERY_THUMBNAIL_SIDE_PX)
        assertTrue(loaded.bitmap.height in 1..GALLERY_THUMBNAIL_SIDE_PX)
        Mockito.verify(existingResolver, Mockito.never()).openInputStream(Mockito.any())
        Mockito.verify(existingResolver, Mockito.never()).loadThumbnail(
            Mockito.any(Uri::class.java),
            Mockito.any(Size::class.java),
            Mockito.nullable(CancellationSignal::class.java),
        )

        // Once the file is deleted outside the app, the cached thumbnail MUST NOT be served
        // and MUST be evicted immediately.
        val deletedResolver = Mockito.mock(ContentResolver::class.java)
        Mockito
            .`when`(
                deletedResolver.query(
                    Mockito.eq(safPhotoUri),
                    Mockito.any(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                ),
            ).thenThrow(grapheneOsMissingSafError())

        val afterDelete = GalleryThumbnailStore.load(deletedResolver, cacheDir, safPhotoUri)
        assertEquals(GalleryThumbnailResult.Stale, afterDelete)
        assertFalse(GalleryThumbnailStore.thumbFile(cacheDir).exists())
        assertFalse(GalleryThumbnailStore.keyFile(cacheDir).exists())
    }

    @Test
    fun streamDecodePopulatesCacheOnMissAndEmptyQueryCursorEvictsCache() {
        val cacheDir = tempFolder.newFolder("cache-stream-populate")
        val jpeg = sampleJpegBytes(width = 240, height = 120)

        val resolver = Mockito.mock(ContentResolver::class.java)
        Mockito
            .`when`(
                resolver.query(
                    Mockito.eq(safPhotoUri),
                    Mockito.any(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                ),
            ).thenAnswer { existingRowCursor() }
        Mockito
            .`when`(
                resolver.loadThumbnail(
                    Mockito.eq(safPhotoUri),
                    Mockito.any(Size::class.java),
                    Mockito.nullable(CancellationSignal::class.java),
                ),
            ).thenThrow(IOException("SAF provider lacks thumbnail support"))
        Mockito.`when`(resolver.getType(safPhotoUri)).thenReturn("image/jpeg")
        Mockito.`when`(resolver.openInputStream(safPhotoUri)).thenAnswer { ByteArrayInputStream(jpeg) }

        val first = assertIs<GalleryThumbnailResult.Loaded>(GalleryThumbnailStore.load(resolver, cacheDir, safPhotoUri))
        assertTrue(first.bitmap.width <= GALLERY_THUMBNAIL_SIDE_PX)
        assertTrue(first.bitmap.height <= GALLERY_THUMBNAIL_SIDE_PX)
        assertTrue(GalleryThumbnailStore.thumbFile(cacheDir).isFile)

        // Empty cursor (e.g. deleted MediaStore row) must evict the cached thumbnail and report Stale.
        val emptyResolver = Mockito.mock(ContentResolver::class.java)
        Mockito
            .`when`(
                emptyResolver.query(
                    Mockito.eq(safPhotoUri),
                    Mockito.any(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                ),
            ).thenAnswer { emptyRowCursor() }

        assertEquals(GalleryThumbnailResult.Stale, GalleryThumbnailStore.load(emptyResolver, cacheDir, safPhotoUri))
        assertFalse(GalleryThumbnailStore.thumbFile(cacheDir).exists())
        assertFalse(GalleryThumbnailStore.keyFile(cacheDir).exists())
    }

    @Test
    fun resumeRefreshEvictsThumbnailAndClearsUriWhenFileDeletedInBackground() {
        val cacheDir = tempFolder.newFolder("cache-resume")
        GalleryThumbnailStore.cacheFromBytes(cacheDir, safPhotoUri, sampleJpegBytes())

        val resolver = Mockito.mock(ContentResolver::class.java)
        Mockito
            .`when`(
                resolver.query(
                    Mockito.eq(safPhotoUri),
                    Mockito.any(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                    Mockito.isNull(),
                ),
            ).thenThrow(grapheneOsMissingSafError())

        val vm = viewModelWithResolver(resolver, cacheDir)
        vm.lastCaptureUriMutable.value = safPhotoUri
        vm.galleryThumbnailMutable.value = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)

        vm.refreshLastCaptureThumbnailOnResume(ioDispatcher = Dispatchers.Unconfined)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        assertNull(vm.lastCaptureUri.value)
        assertNull(vm.galleryThumbnail.value)
        assertFalse(GalleryThumbnailStore.thumbFile(cacheDir).exists())
        assertFalse(GalleryThumbnailStore.keyFile(cacheDir).exists())
    }

    @Test
    fun existingSafVideoWithoutThumbnailKeepsLastCaptureUri() =
        runBlocking {
            val cacheDir = tempFolder.newFolder("cache-video")
            val resolver = Mockito.mock(ContentResolver::class.java)
            Mockito
                .`when`(
                    resolver.query(
                        Mockito.eq(safVideoUri),
                        Mockito.any(),
                        Mockito.isNull(),
                        Mockito.isNull(),
                        Mockito.isNull(),
                    ),
                ).thenAnswer { existingRowCursor("VID_20261230_120000_000.mp4") }
            Mockito
                .`when`(
                    resolver.loadThumbnail(
                        Mockito.eq(safVideoUri),
                        Mockito.any(Size::class.java),
                        Mockito.nullable(CancellationSignal::class.java),
                    ),
                ).thenThrow(IOException("SAF video thumbnail unsupported"))
            Mockito.`when`(resolver.getType(safVideoUri)).thenReturn("video/mp4")

            val vm = viewModelWithResolver(resolver, cacheDir)
            vm.lastCaptureUriMutable.value = safVideoUri

            val thumb = vm.loadThumbnail(safVideoUri, ioDispatcher = Dispatchers.Unconfined)
            assertNull(thumb)
            assertEquals(safVideoUri, vm.lastCaptureUri.value)
        }

    @Test
    fun siblingSafContentResolverCallsCatchIllegalArgumentException() {
        val resolver = Mockito.mock(ContentResolver::class.java)
        Mockito
            .`when`(resolver.openOutputStream(Mockito.eq(safPhotoUri)))
            .thenThrow(grapheneOsMissingSafError())
        Mockito
            .`when`(resolver.openOutputStream(Mockito.eq(safPhotoUri), Mockito.anyString()))
            .thenThrow(grapheneOsMissingSafError())
        Mockito
            .`when`(resolver.openInputStream(Mockito.eq(safPhotoUri)))
            .thenThrow(grapheneOsMissingSafError())
        Mockito
            .`when`(resolver.openFileDescriptor(Mockito.eq(safPhotoUri), Mockito.anyString()))
            .thenThrow(grapheneOsMissingSafError())

        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val tmpVideo = tempFolder.newFile("clip.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertNull(MediaStoreSaver.saveJpegBytesToUri(resolver, safPhotoUri, byteArrayOf(1, 2, 3)))
        assertNull(MediaStoreSaver.saveBitmapToUri(resolver, safPhotoUri, bmp))
        assertNull(MediaStoreSaver.saveVideoFileToUri(resolver, safPhotoUri, tmpVideo))
        bmp.recycle()

        // writeCaptureExif / writeRawCaptureExif must also survive a vanished SAF URI without throwing.
        val cacheDir = tempFolder.newFolder("cache-exif")
        val vm = viewModelWithResolver(resolver, cacheDir)
        vm.writeCaptureExif(safPhotoUri, sourceJpeg = null, rotationDegrees = 0)
        vm.writeRawCaptureExif(safPhotoUri, sourceJpeg = null, rotationDegrees = 0)
    }
}
