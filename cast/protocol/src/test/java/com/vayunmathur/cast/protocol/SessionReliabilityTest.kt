package com.vayunmathur.cast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionReliabilityTest {

    @Test
    fun `backoff doubles and caps`() {
        assertEquals(500L, backoffDelayMs(1))
        assertEquals(1_000L, backoffDelayMs(2))
        assertEquals(2_000L, backoffDelayMs(3))
        assertEquals(4_000L, backoffDelayMs(4))
        assertEquals(4_000L, backoffDelayMs(10))
        assertEquals(1_500L, backoffTotalMs(3))
        assertTrue(backoffTotalMs(SessionTimeouts.CONNECT_ATTEMPTS) < 5_000L)
    }

    @Test
    fun `watchdog declares a silent peer dead at the bound`() {
        val watchdog = HeartbeatWatchdog(timeoutMs = 1_000L)
        assertFalse(watchdog.isAlive(0L))
        watchdog.arm(100L)
        assertTrue(watchdog.isAlive(100L))
        assertTrue(watchdog.isAlive(1_099L))
        assertFalse(watchdog.isAlive(1_100L))
        watchdog.note(1_100L)
        assertTrue(watchdog.isAlive(1_500L))
        assertEquals(400L, watchdog.silenceMs(1_500L))
        watchdog.reset()
        assertFalse(watchdog.isAlive(1_500L))
    }

    @Test
    fun `a transport that never replies fails within the configure bound`() {
        // Fake transport that never replies: no note() ever arrives, so the
        // watchdog must declare it dead at exactly the heartbeat timeout,
        // not after an unbounded wait.
        val watchdog = HeartbeatWatchdog(SessionTimeouts.HEARTBEAT_TIMEOUT_MS)
        watchdog.arm(0L)
        assertTrue(watchdog.isAlive(SessionTimeouts.HEARTBEAT_TIMEOUT_MS - 1))
        assertFalse(watchdog.isAlive(SessionTimeouts.HEARTBEAT_TIMEOUT_MS))
    }
}
