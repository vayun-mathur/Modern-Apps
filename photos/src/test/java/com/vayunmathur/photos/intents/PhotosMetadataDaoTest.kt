package com.vayunmathur.photos.intents

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.data.PhotoDatabase
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** DAO behaviour behind SearchPhotosIntent: filters, trash exclusion, cap. */
@RunWith(RobolectricTestRunner::class)
class PhotosMetadataDaoTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val db: PhotoDatabase = Room.inMemoryDatabaseBuilder(context, PhotoDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val dao = db.photoDao()

    @AfterTest fun closeDb() = db.close()

    private fun photo(name: String, date: Long, album: String?, trashed: Boolean = false) = Photo(
        name = name, uri = "content://media/external/images/media/$name", date = date,
        width = 4000, height = 3000, dateModified = date, exifSet = true,
        lat = 1.0, long = 2.0, videoData = null, panoData = null,
        isTrashed = trashed, album = album, mimeType = "image/jpeg",
        ocrText = "secret text", clipEmbedding = byteArrayOf(1, 2, 3),
    )

    @Test fun searchFiltersByAlbumDateAndNameExcludingTrashed() = runTest {
        dao.upsertAll(
            listOf(
                photo("beach1.jpg", 1_000L, "Camera"),
                photo("beach2.jpg", 2_000L, "Camera"),
                photo("beach3.jpg", 3_000L, "Screenshots"),
                photo("beach4.jpg", 4_000L, "Camera", trashed = true),
                photo("mountain.jpg", 5_000L, "Camera"),
            ),
        )
        val all = dao.searchPhotoMetadata(null, 0L, Long.MAX_VALUE, photoNamePattern(""), 10)
        assertEquals(4, all.size)
        assertEquals(4, dao.countPhotoMetadata(null, 0L, Long.MAX_VALUE, photoNamePattern("")))
        // Newest first, trashed excluded despite matching every other filter.
        assertEquals("mountain.jpg", all.first().name)

        val camera = dao.searchPhotoMetadata("camera", 0L, Long.MAX_VALUE, photoNamePattern("beach"), 10)
        assertEquals(listOf("beach2.jpg", "beach1.jpg"), camera.map { it.name })
        assertEquals(2, dao.countPhotoMetadata("camera", 0L, Long.MAX_VALUE, photoNamePattern("beach")))

        val ranged = dao.searchPhotoMetadata(null, 1_500L, 3_000L, photoNamePattern(""), 10)
        assertEquals(listOf("beach3.jpg", "beach2.jpg"), ranged.map { it.name })

        val capped = dao.searchPhotoMetadata(null, 0L, Long.MAX_VALUE, photoNamePattern(""), 2)
        assertEquals(2, capped.size)
        // Count is uncapped even when the hit list is capped.
        assertEquals(4, dao.countPhotoMetadata(null, 0L, Long.MAX_VALUE, photoNamePattern("")))
    }
}
