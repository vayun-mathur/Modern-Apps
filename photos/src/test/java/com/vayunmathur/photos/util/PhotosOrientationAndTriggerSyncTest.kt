package com.vayunmathur.photos.util

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.location.Address
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ZoomState
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.ExifResult
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.data.PhotoExifTarget
import com.vayunmathur.photos.data.PhotoScanRepository
import com.vayunmathur.photos.data.PhotosRepository
import com.vayunmathur.photos.platform.PhotoMapViewModel
import com.vayunmathur.photos.platform.SyncWorker
import com.vayunmathur.photos.platform.displayDimensions
import com.vayunmathur.photos.platform.readAndPersistPhotoExif
import com.vayunmathur.photos.platform.setExifData
import com.vayunmathur.photos.platform.syncPhotos
import com.vayunmathur.photos.ui.PhotoDetailView
import com.vayunmathur.photos.ui.ocrLayoutOverride
import com.vayunmathur.photos.ui.photoExifOverride
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
class PhotosOrientationAndTriggerSyncTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: Application get() = context.applicationContext as Application

    @BeforeTest
    fun setup() {
        runCatching {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }

    @AfterTest
    fun tearDown() {
        photoExifOverride = null
        ocrLayoutOverride = null
    }

    @Test
    fun displayDimensionsSwapsForQuarterTurnsOnly() {
        // Portrait JPEG stored in sensor landscape (4080x3060) with EXIF orientation 90/270
        // must normalize to 3060x4080 so it matches upright-baked AVIFs.
        assertEquals(3060 to 4080, displayDimensions(4080, 3060, 90))
        assertEquals(3060 to 4080, displayDimensions(4080, 3060, 270))
        assertEquals(3060 to 4080, displayDimensions(4080, 3060, -90))
        assertEquals(4080 to 3060, displayDimensions(4080, 3060, 0))
        assertEquals(4080 to 3060, displayDimensions(4080, 3060, 180))
        assertEquals(4080 to 3060, displayDimensions(4080, 3060, 360))
    }

    @Test
    fun formatAddressLabelJoinsDistinctNonBlankParts() {
        assertNull(PhotoMapViewModel.formatAddressLabel(null))
        assertNull(PhotoMapViewModel.formatAddressLabel(Address(Locale.US)))

        val full = Address(Locale.US).apply {
            locality = "Mountain View"
            adminArea = "California"
            countryName = "United States"
        }
        assertEquals(
            "Mountain View, California, United States",
            PhotoMapViewModel.formatAddressLabel(full),
        )

        val deduped = Address(Locale.US).apply {
            locality = "Singapore"
            adminArea = "Singapore"
            countryName = "Singapore"
        }
        assertEquals("Singapore", PhotoMapViewModel.formatAddressLabel(deduped))

        val partial = Address(Locale.US).apply {
            locality = "   "
            adminArea = null
            countryName = "Japan"
        }
        assertEquals("Japan", PhotoMapViewModel.formatAddressLabel(partial))
    }

    @Test
    fun formatCoordinatesFormatsCardinalHemispheres() {
        assertEquals("37.4220° N, 122.0841° W", PhotoMapViewModel.formatCoordinates(37.4220, -122.0841))
        assertEquals("33.8688° S, 151.2093° E", PhotoMapViewModel.formatCoordinates(-33.8688, 151.2093))
        assertEquals("0.0000° N, 0.0000° E", PhotoMapViewModel.formatCoordinates(0.0, 0.0))
    }

    @Test
    fun requestCountryNameReturnsUnknownForInvalidCoords() {
        assertFalse(PhotoMapViewModel.isValidCoordinates(91.0, 181.0))
        assertFalse(PhotoMapViewModel.isValidCoordinates(-90.1, 0.0))
        assertFalse(PhotoMapViewModel.isValidCoordinates(Double.NaN, 10.0))
        assertFalse(PhotoMapViewModel.isValidCoordinates(10.0, Double.POSITIVE_INFINITY))
        assertTrue(PhotoMapViewModel.isValidCoordinates(37.4220, -122.0841))
        assertTrue(PhotoMapViewModel.isValidCoordinates(-90.0, 180.0))

        val vm = PhotoMapViewModel(app)
        vm.requestCountryName(1L, 91.0, 181.0)
        assertEquals("Unknown", vm.countryNames.value[1L])
        vm.requestCountryName(2L, Double.NaN, 0.0)
        assertEquals("Unknown", vm.countryNames.value[2L])
    }

    @Test
    fun rearmObserverChainsBehindExistingSyncWork() {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(SyncWorker.WORK_NAME).result.get()

        // Enqueue an initial SyncWorker job, then verify KEEP drops a second
        // enqueue while rearmObserver (APPEND_OR_REPLACE) chains the observer.
        SyncWorker.runOnce(context)
        val afterRunOnce = wm.getWorkInfosForUniqueWork(SyncWorker.WORK_NAME).get()
            .filter { !it.state.isFinished }
        assertEquals(1, afterRunOnce.size)

        SyncWorker.enqueue(context)
        val afterKeep = wm.getWorkInfosForUniqueWork(SyncWorker.WORK_NAME).get()
            .filter { !it.state.isFinished }
        assertEquals(1, afterKeep.size, "KEEP must not add a second item while work is active")

        SyncWorker.rearmObserver(context)
        val afterRearm = wm.getWorkInfosForUniqueWork(SyncWorker.WORK_NAME).get()
            .filter { !it.state.isFinished }
        assertEquals(2, afterRearm.size, "rearmObserver must chain next observer behind active SyncWorker")
    }

    private class FakePhotosRepo(context: Context) : PhotosRepository(context) {
        val upserted = mutableListOf<Photo>()
        override suspend fun getAllForSync(): List<Photo> = emptyList()
        override suspend fun deleteByIds(ids: List<Long>) {}
        override suspend fun upsertAll(photos: List<Photo>) {
            upserted += photos
        }
        override suspend fun updateSyncFields(photos: List<Photo>) {
            upserted += photos
        }
        override suspend fun setFavorite(ids: List<Long>, value: Boolean) {}
    }

    private class OrientationMediaProvider(
        private val imageRows: List<Array<Any?>>,
        private val videoRows: List<Array<Any?>>,
    ) : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor = throw UnsupportedOperationException("bundle query only")

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            queryArgs: Bundle?,
            cancellationSignal: android.os.CancellationSignal?,
        ): Cursor {
            val isVideo = uri.toString().contains("/video/")
            val rows = if (isVideo) videoRows else imageRows
            val columns = projection ?: FULL_COLUMNS
            val cursor = MatrixCursor(columns)
            for (row in rows) {
                val byName = FULL_COLUMNS.zip(row).toMap()
                cursor.addRow(columns.map { byName[it] })
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        companion object {
            val FULL_COLUMNS = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.WIDTH,
                MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.ORIENTATION,
                MediaStore.MediaColumns.IS_TRASHED,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
                MediaStore.MediaColumns.IS_FAVORITE,
                MediaStore.Video.Media.DURATION,
            )
        }
    }

    private fun mediaRow(
        id: Long,
        name: String,
        width: Int,
        height: Int,
        orientation: Int?,
        mimeType: String = "image/jpeg",
        duration: Long? = null,
    ): Array<Any?> = arrayOf(
        id, name, 1_700_000_000_000L, 1_700_000_000L, 1_700_000_000L,
        width, height, orientation, 0, mimeType, "Camera", 0, duration,
    )

    @Test
    fun readCursorRowSwapsDimensionsForQuarterTurnOrientations() = runBlocking<Unit> {
        val provider = OrientationMediaProvider(
            imageRows = listOf(
                mediaRow(1L, "rot90.jpg", 4080, 3060, 90),
                mediaRow(2L, "rot270.jpg", 4080, 3060, 270),
                mediaRow(3L, "rot0.jpg", 4080, 3060, 0),
                mediaRow(4L, "rot180.jpg", 4080, 3060, 180),
                mediaRow(5L, "rotnull.jpg", 4080, 3060, null),
            ),
            videoRows = listOf(
                mediaRow(6L, "portrait.mp4", 1920, 1080, 90, mimeType = "video/mp4", duration = 5_000L),
            ),
        )
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)

        val repo = FakePhotosRepo(context)
        assertTrue(syncPhotos(context, repo, null, 0L))
        val byId = repo.upserted.associateBy { it.id }

        assertEquals(3060 to 4080, byId.getValue(1L).let { it.width to it.height })
        assertEquals(3060 to 4080, byId.getValue(2L).let { it.width to it.height })
        assertEquals(4080 to 3060, byId.getValue(3L).let { it.width to it.height })
        assertEquals(4080 to 3060, byId.getValue(4L).let { it.width to it.height })
        assertEquals(4080 to 3060, byId.getValue(5L).let { it.width to it.height })
        assertEquals(1080 to 1920, byId.getValue(6L).let { it.width to it.height })
    }

    @Test
    fun setExifDataDrainsRowsInsertedMidPassWithoutLooping() = runBlocking<Unit> {
        var calls = 0
        val written = mutableListOf<ExifResult>()
        val scanRepo = object : PhotoScanRepository(context) {
            override suspend fun getUnscannedForExif(): List<PhotoExifTarget> {
                calls++
                return when (calls) {
                    1 -> listOf(PhotoExifTarget(10L, "content://media/external/images/media/10"))
                    // Simulates a photo inserted while batch 1 was running, plus a stale row.
                    2 -> listOf(
                        PhotoExifTarget(10L, "content://media/external/images/media/10"),
                        PhotoExifTarget(11L, "content://media/external/images/media/11"),
                    )
                    else -> listOf(PhotoExifTarget(11L, "content://media/external/images/media/11"))
                }
            }

            override suspend fun setExifResults(results: List<ExifResult>) {
                written += results
            }
        }
        setExifData(scanRepo, context)
        assertEquals(listOf(10L, 11L), written.map { it.id })
    }

    @Test
    fun readAndPersistPhotoExifWritesSingleRowResult() = runBlocking<Unit> {
        val written = mutableListOf<ExifResult>()
        val scanRepo = object : PhotoScanRepository(context) {
            override suspend fun setExifResults(results: List<ExifResult>) {
                written += results
            }
        }
        val fresh = Photo(
            id = 42L,
            name = "fresh.jpg",
            uri = "content://media/external/images/media/42",
            date = 1_700_000_000_000L,
            width = 4000,
            height = 3000,
            dateModified = 1_700_000_000L,
            exifSet = false,
            lat = null,
            long = null,
            videoData = null,
            panoData = null,
        )
        val result = readAndPersistPhotoExif(context, fresh, scanRepo)
        assertEquals(42L, result.id)
        assertEquals(listOf(result), written)
    }

    @Test
    fun photoDetailViewReadsImmediateExifForUnscannedPhoto() {
        ocrLayoutOverride = { _, _ -> null }
        var exifReads = 0
        photoExifOverride = { _, p ->
            exifReads++
            ExifResult(id = p.id, lat = 37.4220, long = -122.0841, pano = null)
        }
        val unscanned = Photo(
            id = 99L,
            name = "new_shot.jpg",
            uri = "content://media/external/images/media/99",
            date = 1_700_000_000_000L,
            width = 3060,
            height = 4080,
            dateModified = 1_700_000_000L,
            exifSet = false,
            lat = null,
            long = null,
            videoData = null,
            panoData = null,
        )
        val mapVm = PhotoMapViewModel(app)
        composeRule.setContent {
            DynamicTheme {
                val pager = rememberPagerState { 1 }
                PhotoDetailView(
                    photo = unscanned,
                    context = app,
                    photoMapViewModel = mapVm,
                    pagerState = pager,
                    pageIndex = 0,
                    isSettled = true,
                    isMetadataVisible = true,
                    currentZoom = remember { mutableStateOf(ZoomState()) },
                    onZoomUpdate = {},
                    onToggleMetadata = {},
                    onEditPhoto = {},
                )
            }
        }
        composeRule.waitUntil(5_000) { exifReads == 1 }
        composeRule.onNodeWithText("new_shot.jpg").assertIsDisplayed()
        // Immediate EXIF populated lat/long on the displayed metadata without waiting for ExifWorker.
        val expectedCoords = PhotoMapViewModel.formatCoordinates(37.4220, -122.0841)
        val locationPrefix = context.getString(R.string.location, "").trim()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(locationPrefix, substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val resolved = mapVm.countryNames.value[99L]
        assertTrue(resolved == null || resolved == expectedCoords)
    }
}
