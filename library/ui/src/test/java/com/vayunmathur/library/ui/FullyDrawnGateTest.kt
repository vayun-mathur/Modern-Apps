package com.vayunmathur.library.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One-shot contract behind the TTFD signal. */
class FullyDrawnGateTest {

    @Test fun firstSignalWinsAndLaterSignalsAreNoOps() {
        val gate = FullyDrawnGate()
        assertFalse(gate.hasFired)
        assertTrue(gate.signal())
        assertTrue(gate.hasFired)
        assertFalse(gate.signal())
        assertFalse(gate.signal())
    }
}
