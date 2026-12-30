package com.vayunmathur.recorder.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pure unit tests for microphone amplitude normalization and scrolling waveform buffers. */
class WaveformLevelsTest {
    @Test
    fun normalizeAmplitudeClampsBoundsAndIsMonotonic() {
        assertEquals(MIN_WAVEFORM_LEVEL, normalizeAmplitude(-100))
        assertEquals(MIN_WAVEFORM_LEVEL, normalizeAmplitude(0))
        assertEquals(MAX_WAVEFORM_LEVEL, normalizeAmplitude(MAX_RAW_AMPLITUDE))
        assertEquals(MAX_WAVEFORM_LEVEL, normalizeAmplitude(MAX_RAW_AMPLITUDE * 4))

        val checkpoints = listOf(0, 128, 512, 1_024, 4_096, 8_192, 16_384, 24_576, MAX_RAW_AMPLITUDE)
        val normalized = checkpoints.map(::normalizeAmplitude)
        for (i in 1 until normalized.size) {
            assertTrue(
                normalized[i] > normalized[i - 1],
                "expected strictly increasing response at index $i: ${normalized[i - 1]} -> ${normalized[i]}",
            )
            assertTrue(normalized[i] in MIN_WAVEFORM_LEVEL..MAX_WAVEFORM_LEVEL)
        }

        // Perceptual curve lifts quiet speech well above raw linear ratio.
        val quietLevel = normalizeAmplitude(1_024)
        assertTrue(quietLevel > 0.20f, "expected quiet speech to show clear motion, got $quietLevel")
    }

    @Test
    fun appendWaveformSampleCapsWindowAndDropsOldest() {
        assertEquals(emptyList(), appendWaveformSample(listOf(0.2f), 0.5f, maxBars = 0))

        var levels = emptyList<Float>()
        for (step in 1..6) {
            levels = appendWaveformSample(levels, step * 0.1f, maxBars = 4)
        }
        assertEquals(4, levels.size)
        assertEquals(listOf(0.3f, 0.4f, 0.5f, 0.6f), levels)

        // Clamps out-of-range samples and trims pre-oversized input lists.
        val trimmed = appendWaveformSample(listOf(0.1f, 0.2f, 0.3f, 0.4f, 0.5f), 2.5f, maxBars = 3)
        assertEquals(listOf(0.4f, 0.5f, MAX_WAVEFORM_LEVEL), trimmed)
        assertEquals(listOf(0f), appendWaveformSample(emptyList(), -0.4f, maxBars = 3))
    }

    @Test
    fun waveformBufferAppendsWithCapAndClearsCleanly() {
        var buffer = WaveformBuffer(maxBars = 3)
        buffer =
            buffer
                .append(0.1f)
                .append(0.2f)
                .append(0.3f)
                .append(0.4f)
        assertEquals(listOf(0.2f, 0.3f, 0.4f), buffer.levels)

        val cleared = buffer.clear()
        assertEquals(emptyList(), cleared.levels)
        assertEquals(3, cleared.maxBars)
    }

    @Test
    fun formatRecordingTimerPadsMinutesAndHandlesHours() {
        assertEquals("00:00", formatRecordingTimer(-5_000L))
        assertEquals("00:00", formatRecordingTimer(0L))
        assertEquals("00:14", formatRecordingTimer(14_000L))
        assertEquals("01:05", formatRecordingTimer(65_000L))
        assertEquals("10:00", formatRecordingTimer(600_000L))
        assertEquals("1:00:00", formatRecordingTimer(3_600_000L))
        assertEquals("1:01:01", formatRecordingTimer(3_661_000L))
    }
}
