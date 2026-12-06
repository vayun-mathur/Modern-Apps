package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TtftTimingTest {

    @Test fun ttftDecomposesIntoQueueAndPrefill() {
        var now = 1_000L
        val timing = TtftTiming { now }
        timing.markSend()
        now = 1_040L
        timing.markEngineReady()
        now = 1_050L
        timing.markPrefillStart()
        now = 1_400L
        timing.markFirstToken()
        assertEquals(40L, timing.queueWaitMillis())
        assertEquals(360L, timing.setupAndPrefillMillis())
        assertEquals(350L, timing.prefillMillis())
        assertEquals(400L, timing.ttftMillis())
        assertTrue(timing.summary().contains("total=400ms"), timing.summary())
    }

    @Test fun firstTokenMarkOnlyCountsOnce() {
        var now = 0L
        val timing = TtftTiming { now }
        timing.markSend()
        timing.markFirstToken()
        now = 9_999L
        timing.markFirstToken()
        assertEquals(0L, timing.ttftMillis())
    }

    @Test fun unmarkedTurnReportsNullsNotZeros() {
        val timing = TtftTiming { 5L }
        assertNull(timing.ttftMillis())
        assertNull(timing.queueWaitMillis())
        assertTrue(timing.summary().contains("total=-"), timing.summary())
    }

    @Test fun explicitSendTimeSeedsQueueWait() {
        var now = 500L
        val timing = TtftTiming { now }
        timing.markSend(atMillis = 100L)
        timing.markEngineReady()
        assertEquals(400L, timing.queueWaitMillis())
        // A second send mark never moves the first one.
        timing.markSend(atMillis = 0L)
        assertEquals(400L, timing.queueWaitMillis())
    }
}
