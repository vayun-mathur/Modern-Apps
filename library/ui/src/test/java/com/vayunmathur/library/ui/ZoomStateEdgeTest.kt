package com.vayunmathur.library.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

class ZoomStateEdgeTest {
    @Test
    fun transformedHandlesDegenerateScaleAndInvalidZoomChange() {
        val start = ZoomState(scale = 2f, offset = Offset(10f, -5f))
        assertEquals(start, start.transformed(Float.NaN, Offset.Zero, Offset.Zero, IntSize(100, 100)))
        assertEquals(start, start.transformed(0f, Offset.Zero, Offset.Zero, IntSize(100, 100)))
        assertEquals(start, start.transformed(-1f, Offset.Zero, Offset.Zero, IntSize(100, 100)))
        // maxScale < 1f must clamp cleanly to 1f instead of throwing IllegalArgumentException.
        assertEquals(ZoomState(), start.transformed(1.5f, Offset.Zero, Offset.Zero, IntSize(100, 100), maxScale = 0.5f))
    }
}
