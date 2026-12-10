package com.vayunmathur.watch.wear

import com.vayunmathur.watch.wear.ui.WearRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WearRouteTest {
    @Test
    fun `status is the wear route`() {
        assertEquals(WearRoute.Status, WearRoute.Status)
    }

    @Test
    fun `faces is a distinct wear route`() {
        assertEquals(WearRoute.Faces, WearRoute.Faces)
        assertTrue(WearRoute.Faces != WearRoute.Status)
    }

    @Test
    fun `route key round-trips and unknown key falls back to status`() {
        assertEquals(WearRoute.Status, WearRoute.fromKey(WearRoute.Status.key))
        assertEquals(WearRoute.Faces, WearRoute.fromKey(WearRoute.Faces.key))
        assertEquals(WearRoute.Status, WearRoute.fromKey(null))
        assertEquals(WearRoute.Status, WearRoute.fromKey("unknown"))
    }
}
