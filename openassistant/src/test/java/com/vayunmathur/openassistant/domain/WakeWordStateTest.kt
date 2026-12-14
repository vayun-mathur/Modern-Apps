package com.vayunmathur.openassistant.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pins the framework availability-code mapping and stored-name recovery. */
class WakeWordStateTest {
    @Test
    fun availabilityCodesMapToStates() {
        assertEquals(WakeWordState.HARDWARE_UNAVAILABLE, WakeWordState.fromAvailability(-2))
        assertEquals(WakeWordState.KEYPHRASE_UNSUPPORTED, WakeWordState.fromAvailability(-1))
        assertEquals(WakeWordState.NEEDS_ENROLLMENT, WakeWordState.fromAvailability(1))
        assertEquals(WakeWordState.LISTENING, WakeWordState.fromAvailability(2))
        assertEquals(WakeWordState.ERROR, WakeWordState.fromAvailability(3))
    }

    @Test
    fun unknownAvailabilityIsError() {
        assertEquals(WakeWordState.ERROR, WakeWordState.fromAvailability(0))
        assertEquals(WakeWordState.ERROR, WakeWordState.fromAvailability(99))
    }

    @Test
    fun storedNamesRoundTripAndRecover() {
        for (state in WakeWordState.entries) {
            assertEquals(state, WakeWordState.fromStored(state.name))
        }
        assertEquals(WakeWordState.DISABLED, WakeWordState.fromStored(null))
        assertEquals(WakeWordState.DISABLED, WakeWordState.fromStored("not-a-state"))
    }
}
