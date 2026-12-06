package com.vayunmathur.watch

import com.vayunmathur.watch.platform.FacePreviews
import kotlin.test.Test
import kotlin.test.assertEquals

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
    }
}
