package com.vayunmathur.library.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogBufferTest {

    @Test
    fun retainsNewestWithinCap() {
        LogBuffer.clearForTest()
        repeat(LogBuffer.MAX_ENTRIES + 10) { i ->
            LogBuffer.record("D", "Tag", "line $i", null)
        }
        val lines = LogBuffer.snapshot()
        assertEquals(LogBuffer.MAX_ENTRIES, lines.size)
        assertTrue(lines.first().contains("line 10"))
        assertTrue(lines.last().contains("line ${LogBuffer.MAX_ENTRIES + 9}"))
        LogBuffer.clearForTest()
    }

    @Test
    fun formatsThrowable() {
        val line = LogBuffer.format("E", "Tag", "boom", IllegalStateException("bad"), 0L)
        assertTrue(line.contains("E/Tag: boom"))
        assertTrue(line.contains("IllegalStateException: bad"))
    }
}
