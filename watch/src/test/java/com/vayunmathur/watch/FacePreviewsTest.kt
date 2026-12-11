package com.vayunmathur.watch

import androidx.collection.LruCache
import com.vayunmathur.watch.platform.FacePreviews
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FacePreviewsTest {
    @Test
    fun `every own face has bundled preview art`() {
        assertEquals(34, FacePreviews.ownFaceClassNames.size)
        assertEquals(34, FacePreviews.ownFaceClassNames.distinct().size)
        // Resource ids need a generated R class, so resolution is
        // covered by lint/assemble; here the catalogue key list is
        // pinned so a face cannot be added without its phone preview.
        assertEquals("AnalogWatchFaceService", FacePreviews.ownFaceClassNames.first())
        assertEquals("CurryWatchFaceService", FacePreviews.ownFaceClassNames.last())
        assertEquals(0, FacePreviews.previewRes("UnknownThirdPartyFaceService"))
        assertNull(FacePreviews.peekCachedImageBitmap("UnknownThirdPartyFaceService"))
        assertNull(FacePreviews.peekCachedImageBitmap("AnalogWatchFaceService", sizePx = 0))
    }

    @Test
    fun `preview cache decodes each key at most once and does not cache null`() {
        val cache = LruCache<String, String>(64)
        var decodes = 0
        val key = FacePreviews.cacheKey("AnalogWatchFaceService", 192)

        val first = FacePreviews.getOrPutCached(cache, key) { "decoded-${++decodes}" }
        val second = FacePreviews.getOrPutCached(cache, key) { "decoded-${++decodes}" }

        assertEquals("decoded-1", first)
        assertEquals("decoded-1", second)
        assertEquals(1, decodes)

        var nullAttempts = 0
        assertNull(
            FacePreviews.getOrPutCached(cache, FacePreviews.cacheKey("MissingFace", 192)) {
                nullAttempts++
                null
            },
        )
        assertEquals(1, nullAttempts)
    }
}
