package com.vayunmathur.measure.data

import com.vayunmathur.measure.data.model.UnitSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Verifies [MeasurePrefs] corruption recovery and documented default sanitization. */
class MeasurePrefsTest {
    @Test
    fun sanitizeSnapshotRecoversFromNonFiniteAndOutOfRangeCalibration() {
        val fromNan =
            MeasurePrefs.sanitizeSnapshot(
                imperial = true,
                fractional = false,
                trueNorth = false,
                diagnostics = true,
                haptics = false,
                keepOn = false,
                levelPitchRaw = Double.NaN,
                levelRollRaw = 1.5,
                levelEdgeRaw = 0.5,
            )
        assertEquals(UnitSystem.Imperial, fromNan.system)
        assertEquals(false, fromNan.fractional)
        assertEquals(false, fromNan.trueNorth)
        assertEquals(true, fromNan.diagnostics)
        assertEquals(false, fromNan.haptics)
        assertEquals(false, fromNan.keepOn)
        assertNull(fromNan.levelPitch)
        assertNull(fromNan.levelRoll)
        assertNull(fromNan.levelEdge)

        val fromInfinite =
            MeasurePrefs.sanitizeSnapshot(
                imperial = false,
                fractional = true,
                trueNorth = true,
                diagnostics = false,
                haptics = true,
                keepOn = true,
                levelPitchRaw = 1.0,
                levelRollRaw = Double.POSITIVE_INFINITY,
                levelEdgeRaw = 0.0,
            )
        assertNull(fromInfinite.levelPitch)
        assertNull(fromInfinite.levelRoll)

        val fromOutOfRange =
            MeasurePrefs.sanitizeSnapshot(
                imperial = false,
                fractional = true,
                trueNorth = true,
                diagnostics = false,
                haptics = true,
                keepOn = true,
                levelPitchRaw = 361.0,
                levelRollRaw = 0.5,
                levelEdgeRaw = 0.2,
            )
        assertNull(fromOutOfRange.levelPitch)
        assertNull(fromOutOfRange.levelRoll)
    }

    @Test
    fun sanitizeSnapshotPreservesValidCalibrationAndRecoversCorruptEdge() {
        val valid =
            MeasurePrefs.sanitizeSnapshot(
                imperial = false,
                fractional = true,
                trueNorth = true,
                diagnostics = false,
                haptics = true,
                keepOn = true,
                levelPitchRaw = 1.25,
                levelRollRaw = -2.5,
                levelEdgeRaw = Double.NaN,
            )
        assertEquals(UnitSystem.Metric, valid.system)
        assertEquals(1.25, valid.levelPitch)
        assertEquals(-2.5, valid.levelRoll)
        assertNull(valid.levelEdge)
    }
}
