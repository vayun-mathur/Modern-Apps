package com.vayunmathur.home.domain

import kotlin.test.Test
import kotlin.test.assertEquals

/** The phone reconnect schedule: doubling from 1 s, capped at 30 s. */
class ReconnectPolicyTest {
    @Test
    fun backoffDoublesThenCaps() {
        assertEquals(1_000L, ReconnectPolicy.delayMs(0))
        assertEquals(2_000L, ReconnectPolicy.delayMs(1))
        assertEquals(4_000L, ReconnectPolicy.delayMs(2))
        assertEquals(8_000L, ReconnectPolicy.delayMs(3))
        assertEquals(16_000L, ReconnectPolicy.delayMs(4))
        assertEquals(30_000L, ReconnectPolicy.delayMs(5))
        assertEquals(30_000L, ReconnectPolicy.delayMs(30))
    }

    @Test
    fun negativeAttemptIsTheFirstRetry() {
        assertEquals(1_000L, ReconnectPolicy.delayMs(-1))
    }
}
