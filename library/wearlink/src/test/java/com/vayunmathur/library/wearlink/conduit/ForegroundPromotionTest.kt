package com.vayunmathur.library.wearlink.conduit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForegroundPromotionTest {
    /** Stand-in for the conduit host lifecycle the services drive. */
    private class FakeHost {
        var started = false
        var stopped = false

        fun start() {
            started = true
        }

        fun stop() {
            stopped = true
        }
    }

    @Test
    fun deniedPromotionDoesNotThrowAndHostKeepsRunning() {
        var attempts = 0
        val host = FakeHost()
        val promotion =
            ForegroundPromotion {
                attempts++
                if (attempts == 1) throw IllegalStateException("foreground start not allowed")
            }

        // Service onCreate order: host starts, then promotion is
        // attempted. The failing attempt is what used to stopSelf()
        // the conduit service and kill its RFCOMM host; the guarded
        // promotion must leave the started host untouched.
        host.start()
        assertFalse(promotion.tryPromote())
        assertFalse(promotion.isForeground)
        assertTrue(host.started)
        assertFalse(host.stopped, "denied promotion must not stop the host")

        // The next start command / bind retries and can succeed.
        assertTrue(promotion.tryPromote())
        assertTrue(promotion.isForeground)
        assertFalse(host.stopped)
        assertEquals(2, attempts)
    }

    @Test
    fun successfulPromotionLatchesAndIsNotRepeated() {
        var attempts = 0
        val promotion =
            ForegroundPromotion { attempts++ }

        assertTrue(promotion.tryPromote())
        assertTrue(promotion.tryPromote())
        assertEquals(1, attempts)
    }

    @Test
    fun persistentDenialKeepsRetryingWithoutLatching() {
        var attempts = 0
        val promotion =
            ForegroundPromotion {
                attempts++
                throw SecurityException("denied")
            }

        repeat(3) { assertFalse(promotion.tryPromote()) }
        assertFalse(promotion.isForeground)
        assertEquals(3, attempts)
    }

    @Test
    fun guardedStartPrefersForegroundWhenAllowed() {
        var plainStarts = 0
        val mode =
            startWithForegroundFallback(
                foregroundStart = { },
                plainStart = { plainStarts++ },
            )
        assertEquals(ConduitStartMode.FOREGROUND, mode)
        assertEquals(0, plainStarts)
    }

    @Test
    fun guardedStartFallsBackToPlainWhenForegroundDenied() {
        var plainStarts = 0
        val mode =
            startWithForegroundFallback(
                foregroundStart = { throw IllegalStateException("background start not allowed") },
                plainStart = { plainStarts++ },
            )
        assertEquals(ConduitStartMode.PLAIN, mode)
        assertEquals(1, plainStarts)
    }

    @Test
    fun guardedStartReportsFailedWhenBothStartsDenied() {
        val mode =
            startWithForegroundFallback(
                foregroundStart = { throw IllegalStateException("denied") },
                plainStart = { throw IllegalStateException("denied") },
            )
        assertEquals(ConduitStartMode.FAILED, mode)
    }
}
