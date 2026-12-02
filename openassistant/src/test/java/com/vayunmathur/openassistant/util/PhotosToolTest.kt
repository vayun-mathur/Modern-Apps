package com.vayunmathur.openassistant.util

import com.vayunmathur.library.intents.photos.PhotoHitData
import com.vayunmathur.library.intents.photos.PhotoSearchResult
import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import com.vayunmathur.openassistant.domain.ToolRisk
import com.vayunmathur.openassistant.platform.summarizePhotoSearch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Host side of photos_search_photos: spec shape + metadata-only summary. */
class PhotosToolTest {

    @Test fun specIsReadOnlyQueryBasedAndCapped() {
        val spec = ASSISTANT_TOOL_SPECS.single { it.name == "photos_search_photos" }
        assertEquals(ToolRisk.READ, spec.risk)
        assertEquals(
            listOf("query", "album", "from_millis", "to_millis", "limit"),
            spec.params.map { it.name },
        )
        assertTrue(spec.params.none { it.required }, "every photos filter is optional")
        assertTrue(spec.description.contains("never image data"), spec.description)
        assertTrue(spec.params.single { it.name == "limit" }.description.contains("1-10"))
    }

    @Test fun summaryShowsCountAndMetadataLinesOnly() {
        val result = PhotoSearchResult(
            totalCount = 42,
            photos = listOf(
                PhotoHitData(7L, "IMG_1.jpg", 1_700_000_000_000L, 4000, 3000, "Camera", "image/jpeg"),
                PhotoHitData(8L, "IMG_2.jpg", 1_700_000_100_000L, 3000, 4000, null, null),
            ),
        )
        val text = summarizePhotoSearch(result)
        assertTrue(text.startsWith("Found 42 photo(s), showing 2:"), text)
        assertTrue(text.contains("id=7 IMG_1.jpg"), text)
        assertTrue(text.contains("4000x3000"), text)
        assertTrue(text.contains("album=Camera"), text)
        assertFalse(text.contains("content://"), text)
        assertFalse(text.contains("/storage/"), text)
        assertEquals("No photos found", summarizePhotoSearch(PhotoSearchResult(0, emptyList())))
    }

    @Test fun summaryReCapsAtTenEvenIfProviderMisbehaves() {
        val photos = (1..25).map { PhotoHitData(it.toLong(), "p$it.jpg", it.toLong(), 1, 1) }
        val text = summarizePhotoSearch(PhotoSearchResult(25, photos))
        assertEquals(10, text.lines().size - 1)
        assertTrue(text.contains("showing 10"), text)
    }
}
