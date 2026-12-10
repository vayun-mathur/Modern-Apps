package com.vayunmathur.recorder.domain

import kotlin.test.Test
import kotlin.test.assertEquals

/** Transcript assembly rules: joining, appending, and editing cleanup. */
class TranscriptTextTest {
    @Test
    fun joinDropsBlanksAndNormalisesWhitespace() {
        assertEquals("hello world again", joinTranscriptSegments(listOf("  hello ", "", "world\t again ")))
        assertEquals("", joinTranscriptSegments(emptyList()))
        assertEquals("", joinTranscriptSegments(listOf("", "   ")))
    }

    @Test
    fun appendHandlesBlankAndDuplicateTail() {
        assertEquals("hello", appendTranscript("", " hello "))
        assertEquals("hello", appendTranscript("hello", ""))
        assertEquals("hello world", appendTranscript("hello", "world"))
        assertEquals("hello world", appendTranscript("hello world", "world"))
        assertEquals("hello world", appendTranscript("  hello ", " world  "))
    }

    @Test
    fun cleanEditedOnlyTrimsEnds() {
        assertEquals("line one\nline  two", cleanEditedTranscript("  line one\nline  two  "))
        assertEquals("", cleanEditedTranscript("   "))
    }
}
