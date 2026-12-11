package com.vayunmathur.recorder.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure formatting and titling rules: fixed inputs, exact outputs. */
class RecordingFormatTest {
    @Test
    fun durationFormatsMinutesAndHours() {
        assertEquals("0:00", formatDuration(0L))
        assertEquals("0:05", formatDuration(5_000L))
        assertEquals("1:05", formatDuration(65_000L))
        assertEquals("10:00", formatDuration(600_000L))
        assertEquals("1:00:00", formatDuration(3_600_000L))
        assertEquals("1:01:01", formatDuration(3_661_000L))
        assertEquals("0:00", formatDuration(-5_000L))
    }

    @Test
    fun fileSizeUsesBinaryUnits() {
        assertEquals("0 B", formatFileSize(0L))
        assertEquals("512 B", formatFileSize(512L))
        assertEquals("1.5 KB", formatFileSize(1536L))
        assertEquals("2.0 MB", formatFileSize(2L * 1024L * 1024L))
        assertEquals("0 B", formatFileSize(-1L))
    }

    @Test
    fun defaultTitleUsesLabelAndNeverEmpties() {
        assertEquals("Recording 2026-11-18 09:30", defaultRecordingTitle("2026-11-18 09:30"))
        assertEquals("Recording 2026-11-18 09:30", defaultRecordingTitle("  2026-11-18 09:30  "))
        assertEquals("Recording", defaultRecordingTitle(""))
        assertEquals("Recording", defaultRecordingTitle("   "))
    }

    @Test
    fun sanitiseTitleNormalisesAndRejectsBlank() {
        assertEquals("Team standup", sanitiseTitle("  Team   standup  "))
        assertEquals("a b", sanitiseTitle("a\t b"))
        assertNull(sanitiseTitle(""))
        assertNull(sanitiseTitle("   "))
        val capped = assertNotNull(sanitiseTitle("x".repeat(500)))
        assertEquals(MAX_TITLE_CHARS, capped.length)
    }

    @Test
    fun fileNameIsStableAndSortable() {
        assertEquals("recording-1792782600000.m4a", recordingFileName(1_792_782_600_000L))
    }

    @Test
    fun safeRecordingFileNameAcceptsNormalAndRejectsTraversal() {
        assertTrue(isSafeRecordingFileName("recording-1792782600000.m4a"))
        assertFalse(isSafeRecordingFileName(""))
        assertFalse(isSafeRecordingFileName("   "))
        assertFalse(isSafeRecordingFileName(" recording.m4a"))
        assertFalse(isSafeRecordingFileName("."))
        assertFalse(isSafeRecordingFileName(".."))
        assertFalse(isSafeRecordingFileName("../secure_prefs.xml"))
        assertFalse(isSafeRecordingFileName("sub/recording.m4a"))
        assertFalse(isSafeRecordingFileName("sub\\recording.m4a"))
        assertFalse(isSafeRecordingFileName("bad\u0000name.m4a"))
        assertFalse(isSafeRecordingFileName("a".repeat(256)))
    }

    @Test
    fun playbackProgressClampsAndHandlesNonPositiveDuration() {
        assertEquals(0f, formatPlaybackProgress(0L, 0L))
        assertEquals(0f, formatPlaybackProgress(500L, -10L))
        assertEquals(0f, formatPlaybackProgress(-500L, 1_000L))
        assertEquals(0.5f, formatPlaybackProgress(500L, 1_000L))
        assertEquals(1f, formatPlaybackProgress(1_500L, 1_000L))
    }
}
