package com.vayunmathur.recorder.ui

import com.vayunmathur.recorder.ui.components.RecordButtonColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verifies the record/stop button uses a fixed opaque red independent of dynamic theme colors. */
class RecordButtonTest {
    @Test
    fun recordButtonColorIsFixedOpaqueRed() {
        assertEquals(1f, RecordButtonColor.alpha)
        assertTrue(RecordButtonColor.red > 0.7f, "expected dominant red channel, got ${RecordButtonColor.red}")
        assertTrue(RecordButtonColor.green < 0.3f, "expected low green channel, got ${RecordButtonColor.green}")
        assertTrue(RecordButtonColor.blue < 0.3f, "expected low blue channel, got ${RecordButtonColor.blue}")
    }
}
