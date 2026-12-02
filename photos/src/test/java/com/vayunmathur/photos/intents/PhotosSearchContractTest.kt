package com.vayunmathur.photos.intents

import com.vayunmathur.library.intents.photos.PHOTOS_MAX_LIMIT
import com.vayunmathur.library.intents.photos.PhotoHitData
import com.vayunmathur.library.intents.photos.PhotoSearchQuery
import com.vayunmathur.library.intents.photos.PhotoSearchResult
import com.vayunmathur.photos.data.PhotoMetadataRow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

/** Pins the metadata-only wire contract and every provider-side cap. */
class PhotosSearchContractTest {

    @Test fun limitClampsToOneThroughTen() {
        assertEquals(1, validatePhotoSearch(PhotoSearchQuery(limit = 0)).limit)
        assertEquals(1, validatePhotoSearch(PhotoSearchQuery(limit = -4)).limit)
        assertEquals(5, validatePhotoSearch(PhotoSearchQuery(limit = 5)).limit)
        assertEquals(PHOTOS_MAX_LIMIT, validatePhotoSearch(PhotoSearchQuery(limit = 999)).limit)
        assertEquals(10, PHOTOS_MAX_LIMIT)
    }

    @Test fun queryAndAlbumAreTrimmedAndTruncated() {
        val v = validatePhotoSearch(
            PhotoSearchQuery(query = "  " + "a".repeat(500) + "  ", album = "  " + "b".repeat(100) + " "),
        )
        assertEquals(PHOTOS_MAX_QUERY_CHARS, v.query.length)
        assertEquals(PHOTOS_MAX_ALBUM_CHARS, v.album?.length)
        assertEquals(null, validatePhotoSearch(PhotoSearchQuery(album = "   ")).album)
    }

    @Test fun swappedDateRangeIsNormalised() {
        val v = validatePhotoSearch(PhotoSearchQuery(fromMillis = 2_000L, toMillis = 1_000L))
        assertEquals(1_000L, v.fromMillis)
        assertEquals(2_000L, v.toMillis)
        val open = validatePhotoSearch(PhotoSearchQuery())
        assertEquals(null, open.fromMillis)
        assertEquals(null, open.toMillis)
    }

    @Test fun namePatternEscapesLikeWildcards() {
        assertEquals("%beach%", photoNamePattern("beach"))
        assertEquals("%100\\%\\_\\\\%", photoNamePattern("100%_\\"))
    }

    @Test fun resultCapsHitsAndTruncatesFileNames() {
        val rows = (1..25).map { i ->
            PhotoMetadataRow(i.toLong(), "n".repeat(200) + i, 1_000L + i, 4000, 3000, "Camera", "image/jpeg")
        }
        val result = buildPhotoSearchResult(totalCount = 25, rows = rows, limit = 999)
        assertEquals(25, result.totalCount)
        assertEquals(PHOTOS_MAX_LIMIT, result.photos.size)
        assertTrue(result.photos.all { it.fileName.length == PHOTOS_MAX_FILENAME_CHARS })
    }

    @Test fun wireDtosCarryMetadataOnly() {
        val hitFields = PhotoHitData::class.java.declaredFields.filter { !it.isSynthetic && it.name != "Companion" && !it.name.startsWith("$") }.map { it.name }.toSet()
        assertEquals(setOf("id", "fileName", "takenMillis", "width", "height", "album", "mimeType"), hitFields)
        val banned = listOf("uri", "path", "byte", "thumbnail", "lat", "lon", "ocr", "clip", "embedding", "content")
        for (field in hitFields + PhotoSearchResult::class.java.declaredFields.map { it.name }) {
            for (word in banned) {
                assertFalse(field.lowercase().contains(word), "metadata-only violation: $field")
            }
        }
        // The metadata row the provider reads has no URI/location/payload column either.
        val rowFields = PhotoMetadataRow::class.java.declaredFields.filter { !it.isSynthetic && it.name != "Companion" && !it.name.startsWith("$") }.map { it.name }.toSet()
        assertEquals(setOf("id", "name", "date", "width", "height", "album", "mimeType"), rowFields)
    }

    @Test fun serialisedHitHasNoUriOrPath() {
        val json = Json.encodeToString(
            PhotoHitData(7L, "IMG_1.jpg", 123L, 4000, 3000, "Camera", "image/jpeg"),
        )
        assertTrue(json.contains("\"fileName\":\"IMG_1.jpg\""), json)
        assertFalse(json.contains("uri", ignoreCase = true), json)
        assertFalse(json.contains("content://"), json)
        assertFalse(json.contains("/storage/"), json)
    }
}
