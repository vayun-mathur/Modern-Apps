package com.vayunmathur.logviewer.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class LogLevelFilterLetterTest {

    @Test
    fun `filter letter is the letter logcat accepts for every level`() {
        // logcat's filter grammar (FILTERSPEC in `logcat --help`, filterCharToPri in
        // liblog) accepts only V, D, I, W, E, F and S: priority 7 is ANDROID_LOG_FATAL,
        // spelled F. `*:A` is rejected and logcat exits non-zero.
        assertEquals(
            listOf('V', 'D', 'I', 'W', 'E', 'F'),
            LogLevel.entries.map { it.filterLetter },
        )
    }

    @Test
    fun `assert keeps its display letter while filtering as fatal`() {
        assertEquals('A', LogLevel.Assert.letter)
        assertEquals('F', LogLevel.Assert.filterLetter)
        assertEquals("assert", LogLevel.Assert.headerValue)
    }
}
