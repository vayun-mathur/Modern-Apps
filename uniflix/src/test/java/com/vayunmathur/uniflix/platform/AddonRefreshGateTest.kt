package com.vayunmathur.uniflix.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest

/** M4: refresh gate counting and per-addon serialization. */
class AddonRefreshGateTest {

    @Test fun refreshingStaysTrueUntilLastOperationEnds() {
        val states = mutableListOf<Boolean>()
        val gate = AddonRefreshGate { states += it }
        gate.begin(); gate.begin()
        gate.end()
        assertEquals(listOf(true), states, "first end must not clear while one is active")
        gate.end()
        assertEquals(listOf(true, false), states)
    }

    @Test fun sameAddonMutexSerializesDifferentAddonsRunFree() = runTest {
        val gate = AddonRefreshGate {}
        var inside = 0
        var maxInside = 0
        suspend fun critical(dbId: Long) {
            gate.mutexFor(dbId).withLock {
                inside++
                maxInside = maxOf(maxInside, inside)
                kotlinx.coroutines.delay(50)
                inside--
            }
        }
        val a = async { critical(1L) }
        val b = async { critical(1L) }
        a.await(); b.await()
        assertEquals(1, maxInside)
        assertTrue(gate.mutexFor(1L) === gate.mutexFor(1L))
        assertTrue(gate.mutexFor(1L) !== gate.mutexFor(2L))
    }
}
