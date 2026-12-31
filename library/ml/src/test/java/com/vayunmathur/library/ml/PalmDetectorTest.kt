package com.vayunmathur.library.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PalmDetectorTest {
    @Test
    fun unpackParsesMultiplePalms() {
        val first = floatArrayOf(0.91f, 0.2f, 0.3f, 0.5f, 0.6f, 0.15f, 0.1f, 0.55f, 0.6f, 42f, 0.96f, 1f)
        val second = floatArrayOf(0.62f, 0.6f, 0.4f, 0.8f, 0.7f, 0.58f, 0.2f, 0.82f, 0.7f, 28f, 0.35f, 0f)
        val palms = PalmDetector.unpack(first + second)
        assertEquals(2, palms.size)
        assertEquals(0.91f, palms[0].score, 1e-5f)
        assertEquals(0.35f, palms[0].centerX, 1e-5f)
        assertEquals(0.45f, palms[0].centerY, 1e-5f)
        assertEquals(0.5f, palms[0].handSize, 1e-5f)
        assertTrue(palms[0].isOpenPalm)
        assertFalse(palms[1].isOpenPalm)
    }

    @Test
    fun unpackRejectsMalformedLength() {
        assertTrue(PalmDetector.unpack(floatArrayOf()).isEmpty())
        assertTrue(PalmDetector.unpack(floatArrayOf(0.9f, 0.1f, 0.2f)).isEmpty())
    }
}
