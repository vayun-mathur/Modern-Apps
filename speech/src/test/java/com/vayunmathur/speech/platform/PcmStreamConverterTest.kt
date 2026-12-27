package com.vayunmathur.speech.platform

import android.media.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PcmStreamConverterTest {
    @Test
    fun mono16kFastPathPreservesExactSamplesAcrossUnalignedReads() {
        val samples = ShortArray(256) { i -> ((i - 128) * 200).toShort() }
        val bytes = shortsToLeBytes(samples)
        val converter = PcmStreamConverter(16_000, 1, AudioFormat.ENCODING_PCM_16BIT)

        // Feed odd-sized byte slices so a 16-bit sample straddles every read boundary.
        val out = mutableListOf<Short>()
        var pos = 0
        while (pos < bytes.size) {
            val sliceLen = minOf(13, bytes.size - pos)
            val chunk = bytes.copyOfRange(pos, pos + sliceLen)
            out.addAll(converter.process(chunk, chunk.size).toList())
            pos += sliceLen
        }
        assertEquals(samples.toList(), out)
    }

    @Test
    fun downsamplesStereo44100ToMono16000WithMatchingDurationAndAmplitude() {
        val srcRate = 44_100
        val frames = srcRate // 1.0 second
        val stereoBytes = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val tone = (sin(2.0 * PI * 440.0 * i / srcRate) * 12_000.0).toInt().toShort()
            stereoBytes.putShort(tone) // left
            stereoBytes.putShort(tone) // right
        }
        val raw = stereoBytes.array()

        val converter = PcmStreamConverter(srcRate, 2, AudioFormat.ENCODING_PCM_16BIT)
        val out = mutableListOf<Short>()
        var pos = 0
        while (pos < raw.size) {
            val len = minOf(1_003, raw.size - pos)
            val slice = raw.copyOfRange(pos, pos + len)
            out.addAll(converter.process(slice, slice.size).toList())
            pos += len
        }

        // Expect ~16,000 samples (+/- 2 samples due to fractional step rounding).
        assertTrue(abs(out.size - 16_000) <= 2, "expected ~16000 samples, got ${out.size}")
        val rms = PcmStreamConverter.windowRms(out.toShortArray(), 0, out.size)
        // 440 Hz sine wave of amplitude 12,000 has RMS ~8,485.
        assertTrue(rms in 7_500.0..9_000.0, "unexpected resampled RMS: $rms")
    }

    @Test
    fun supports8BitAndFloatPcmEncodings() {
        val pcm8 = byteArrayOf(128.toByte(), 255.toByte(), 0.toByte())
        val conv8 = PcmStreamConverter(16_000, 1, AudioFormat.ENCODING_PCM_8BIT)
        val out8 = conv8.process(pcm8, pcm8.size)
        assertEquals(3, out8.size)
        assertEquals(0, out8[0].toInt())
        assertTrue(out8[1] > 30_000)
        assertTrue(out8[2] < -30_000)

        val floatBuf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        floatBuf.putFloat(0f)
        floatBuf.putFloat(0.5f)
        floatBuf.putFloat(-0.5f)
        val convFloat = PcmStreamConverter(16_000, 1, AudioFormat.ENCODING_PCM_FLOAT)
        val outFloat = convFloat.process(floatBuf.array(), 12)
        assertEquals(3, outFloat.size)
        assertEquals(0, outFloat[0].toInt())
        assertTrue(abs(outFloat[1] - 16_384) <= 2)
        assertTrue(abs(outFloat[2] + 16_384) <= 2)
    }

    @Test
    fun findBestSplitIndexPicksQuietPauseWindow() {
        val samples = ShortArray(16_000 * 29) { 5_000 }
        // Place a 400 ms silent pause starting at 23.0 s.
        val pauseStart = 16_000 * 23
        val pauseEnd = pauseStart + 6_400
        for (i in pauseStart until pauseEnd) {
            samples[i] = 0
        }
        val split =
            PcmStreamConverter.findBestSplitIndex(
                samples = samples,
                length = samples.size,
                minSplit = 16_000 * 20,
                maxSplit = 16_000 * 29,
            )
        assertTrue(
            split in pauseStart..pauseEnd,
            "expected split inside silent pause [$pauseStart, $pauseEnd], got $split",
        )
    }

    private fun shortsToLeBytes(samples: ShortArray): ByteArray {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }
}
