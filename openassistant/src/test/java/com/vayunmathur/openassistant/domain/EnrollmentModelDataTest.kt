package com.vayunmathur.openassistant.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the deterministic enrollment blob layout. */
class EnrollmentModelDataTest {
    @Test
    fun combineIsDeterministicAndRoundTripsSamples() {
        val samples = listOf(byteArrayOf(1, 2, 3), byteArrayOf(), byteArrayOf(9))
        val combined = EnrollmentModelData.combine(samples)
        assertArrayEquals(combined, EnrollmentModelData.combine(samples))
        assertTrue(EnrollmentModelData.isEnrollmentData(combined))
        // Header (5) + per sample: 4-byte length + payload.
        assertEquals(5 + (4 + 3) + (4 + 0) + (4 + 1), combined.size)
        // First length prefix is big-endian 3, followed by the payload.
        assertEquals(3, combined[8].toInt())
        assertArrayEquals(byteArrayOf(1, 2, 3), combined.copyOfRange(9, 12))
    }

    @Test
    fun foreignDataIsNotEnrollmentData() {
        assertFalse(EnrollmentModelData.isEnrollmentData(byteArrayOf(1, 2, 3)))
        assertFalse(EnrollmentModelData.isEnrollmentData(ByteArray(0)))
    }
}
