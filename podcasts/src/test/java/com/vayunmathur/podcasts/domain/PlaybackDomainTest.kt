package com.vayunmathur.podcasts.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlaybackDomainTest {
    @Test
    fun clampsAndFormatsPlaybackSpeed() {
        assertEquals(0.5f, PlaybackDomain.clampSpeed(0.1f))
        assertEquals(3.0f, PlaybackDomain.clampSpeed(5.0f))
        assertEquals(1.0f, PlaybackDomain.clampSpeed(Float.NaN))
        assertEquals("1×", PlaybackDomain.formatSpeed(1.0f))
        assertEquals("1.25×", PlaybackDomain.formatSpeed(1.25f))
        assertEquals("2.5×", PlaybackDomain.formatSpeed(2.5f))
    }

    @Test
    fun ticksSleepTimerToZeroAndSignalsPause() {
        val initial = PlaybackDomain.startSleepTimer(SleepTimerMode.Minutes(5))
        assertTrue(initial.isActive)
        assertEquals(300_000L, initial.remainingMs)

        val (mid, pauseMid) = PlaybackDomain.tickSleepTimer(initial, 60_000L)
        assertFalse(pauseMid)
        assertEquals(240_000L, mid.remainingMs)

        val (done, pauseDone) = PlaybackDomain.tickSleepTimer(mid, 240_000L)
        assertTrue(pauseDone)
        assertFalse(done.isActive)
        assertEquals(SleepTimerMode.Off, done.mode)

        val eoe = PlaybackDomain.startSleepTimer(SleepTimerMode.EndOfEpisode)
        assertTrue(eoe.isActive)
        assertEquals(eoe to false, PlaybackDomain.tickSleepTimer(eoe, 10_000L))
    }

    @Test
    fun normalizesResumePositionAndCompletionThresholds() {
        assertFalse(PlaybackDomain.isCompleted(500_000L, 1_000_000L))
        assertTrue(PlaybackDomain.isCompleted(960_000L, 1_000_000L))
        assertTrue(PlaybackDomain.isCompleted(990_000L, 1_000_000L))
        assertEquals(0L, PlaybackDomain.normalizeResumePosition(1_500L, 600_000L))
        assertEquals(120_000L, PlaybackDomain.normalizeResumePosition(120_000L, 600_000L))
        assertEquals(0L, PlaybackDomain.normalizeResumePosition(595_000L, 600_000L))
        assertEquals(118_000L, PlaybackDomain.computeResumeStart(120_000L, 600_000L))
        assertEquals(0L, PlaybackDomain.computeResumeStart(1_000L, 600_000L))
    }

    @Test
    fun findsActiveChapterAndReordersQueue() {
        val chapters =
            listOf(
                ChapterMark("Ch 1", 0L, 60_000L),
                ChapterMark("Ch 2", 60_000L, 180_000L),
                ChapterMark("Ch 3", 180_000L, 300_000L),
            )
        assertEquals("Ch 1", PlaybackDomain.chapterAt(chapters, 15_000L)?.title)
        assertEquals("Ch 2", PlaybackDomain.chapterAt(chapters, 60_000L)?.title)
        assertEquals("Ch 3", PlaybackDomain.chapterAt(chapters, 250_000L)?.title)

        val q1 = PlaybackDomain.enqueueTail(listOf("a", "b"), "c")
        assertEquals(listOf("a", "b", "c"), q1)
        assertEquals(listOf("a", "b", "c"), PlaybackDomain.enqueueTail(q1, "b"))
        assertEquals(listOf("c", "a", "b"), PlaybackDomain.enqueueNext(q1, "c"))
        assertEquals(listOf("b", "a", "c"), PlaybackDomain.moveQueueItem(q1, 0, 1))
    }

    @Test
    fun validatesUrlsFormatsDurationsAndParsesDates() {
        assertTrue(PlaybackDomain.isHttpUrl("https://static.maproj.org/podcasts/v1/catalog.json"))
        assertFalse(PlaybackDomain.isHttpUrl("javascript:alert(1)"))
        assertFalse(PlaybackDomain.isHttpUrl("https://bad host/feed"))
        assertTrue(PlaybackDomain.isSupportedAudiobookFile("Dune.M4B"))
        assertTrue(PlaybackDomain.isSupportedAudiobookFile("chapter01.opus"))
        assertFalse(PlaybackDomain.isSupportedAudiobookFile("notes.txt"))
        assertEquals("1:02:03", PlaybackDomain.formatDuration(3_723_000L))
        assertEquals("4:05", PlaybackDomain.formatDuration(245_000L))
        assertEquals("1.5 MB", PlaybackDomain.formatFileSize(1_572_864L))
        assertNotNull(DateParsing.parseMillis("Sat, 26 Dec 2026 18:00:00 GMT"))
        assertNotNull(DateParsing.parseMillis("2026-12-26T18:00:00Z"))
        assertEquals(1_760_000_000_000L, DateParsing.parseMillis("1760000000"))
    }
}
