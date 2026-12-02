package com.vayunmathur.library.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A syntactically valid but absurd `Retry-After` delay-seconds value must
 * saturate instead of wrapping: `seconds * 1000` overflows Long for
 * seconds above Long.MAX_VALUE / 1000, and a wrapped negative delay is
 * read by retry callers as "no server delay named" (or worse, passed to
 * a sleeper), silently dropping the server's throttling instruction.
 */
class RetryAfterOverflowTest {

    @Test
    fun hugeDelaySecondsSaturateInsteadOfWrapping() {
        val parsed = RetryAfter.parseMs("9223372036854776", nowMs = 0L)
        assertEquals(Long.MAX_VALUE, parsed)
    }

    @Test
    fun largestNonOverflowingDelayIsExact() {
        // Long.MAX_VALUE / 1000 = 9223372036854775, times 1000 still fits.
        assertEquals(9_223_372_036_854_775_000L, RetryAfter.parseMs("9223372036854775", nowMs = 0L))
    }

    @Test
    fun hugeDelayIsNeverNegative() {
        assertTrue(RetryAfter.parseMs("18446744073709551615", nowMs = 0L) >= 0L)
    }
}
