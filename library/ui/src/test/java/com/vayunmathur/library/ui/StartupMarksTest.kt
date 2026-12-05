package com.vayunmathur.library.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Pure mark/elapsed math behind [StartupTiming], with a fake clock. */
class StartupMarksTest {

    @Test fun elapsedBetweenMarksUsesInjectedClock() {
        var now = 1_000L
        val marks = StartupMarks { now }
        marks.mark(StartupMarks.ACTIVITY_CREATE)
        now = 1_040L
        marks.mark(StartupMarks.BEFORE_CONTENT)
        now = 1_260L
        marks.mark(StartupMarks.FIRST_FRAME)
        assertEquals(260L, marks.elapsed(StartupMarks.ACTIVITY_CREATE, StartupMarks.FIRST_FRAME))
        assertEquals(220L, marks.elapsed(StartupMarks.BEFORE_CONTENT, StartupMarks.FIRST_FRAME))
    }

    @Test fun firstWriteWinsAndMissingMarksYieldNull() {
        var now = 100L
        val marks = StartupMarks { now }
        marks.mark(StartupMarks.ACTIVITY_CREATE)
        now = 999L
        marks.mark(StartupMarks.ACTIVITY_CREATE)
        assertEquals(mapOf(StartupMarks.ACTIVITY_CREATE to 0L), marks.snapshot())
        assertNull(marks.elapsed(StartupMarks.ACTIVITY_CREATE, StartupMarks.FIRST_FRAME))
    }

    @Test fun snapshotIsElapsedSinceFirstMarkInOrder() {
        var now = 500L
        val marks = StartupMarks { now }
        marks.mark(StartupMarks.ACTIVITY_CREATE)
        now = 530L
        marks.mark(StartupMarks.CONTENT_SET)
        now = 575L
        marks.mark(StartupMarks.FIRST_FRAME)
        assertEquals(
            listOf(StartupMarks.ACTIVITY_CREATE, StartupMarks.CONTENT_SET, StartupMarks.FIRST_FRAME),
            marks.snapshot().keys.toList(),
        )
        assertEquals(75L, marks.snapshot()[StartupMarks.FIRST_FRAME])
    }
}
