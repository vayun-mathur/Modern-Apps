package com.vayunmathur.home.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Commissioning state machine, request validation, Thread dataset data. */
class MatterCommissioningTest {
    @Test
    fun lifecycleMoves() {
        assertEquals(
            CommissioningState.COMMISSIONING,
            MatterCommissioning.transition(CommissioningState.DISCOVERED, CommissioningEvent.BEGIN),
        )
        assertEquals(
            CommissioningState.OPERATIONAL,
            MatterCommissioning.transition(CommissioningState.COMMISSIONING, CommissioningEvent.SUCCEED),
        )
        assertEquals(
            CommissioningState.FAILED,
            MatterCommissioning.transition(CommissioningState.COMMISSIONING, CommissioningEvent.FAIL),
        )
        assertEquals(
            CommissioningState.DISCOVERED,
            MatterCommissioning.transition(CommissioningState.FAILED, CommissioningEvent.REDISCOVER),
        )
    }

    @Test
    fun illegalMovesRefused() {
        assertNull(MatterCommissioning.transition(CommissioningState.OPERATIONAL, CommissioningEvent.BEGIN))
        assertNull(MatterCommissioning.transition(CommissioningState.DISCOVERED, CommissioningEvent.SUCCEED))
    }

    @Test
    fun requestValidation() {
        assertTrue(CommissioningRequest(3840, "20202021").isValid)
        assertFalse(CommissioningRequest(4096, "20202021").isValid)
        assertFalse(CommissioningRequest(1, "11111111").isValid)
        assertFalse(CommissioningRequest(1, "1234567").isValid)
        assertFalse(CommissioningRequest(1, "2020AB21").isValid)
    }

    @Test
    fun manualCodeValidation() {
        assertTrue(isValidManualCode("34970112332"))
        assertTrue(isValidManualCode("3497 0112 332"))
        assertTrue(isValidManualCode("349701123323497011233"))
        assertFalse(isValidManualCode("20202021"))
        assertFalse(isValidManualCode("3497011233"))
        assertFalse(isValidManualCode("3497011233A"))
        assertFalse(isValidManualCode(""))
        assertEquals("34970112332", normalizeManualCode("3497-0112-332"))
    }

    @Test
    fun threadDatasetValidation() {
        assertTrue(ThreadDataset("Thread Net", "0123456789ABCDEF", channel = 15).isValid)
        assertFalse(ThreadDataset("", "0123456789ABCDEF").isValid)
        assertFalse(ThreadDataset("Net", "XYZ").isValid)
        assertFalse(ThreadDataset("Net", "0123456789ABCDEF", channel = 5).isValid)
        assertFalse(ThreadDataset("Net", "0123456789ABCDEF", networkKey = "00").isValid)
    }
}
