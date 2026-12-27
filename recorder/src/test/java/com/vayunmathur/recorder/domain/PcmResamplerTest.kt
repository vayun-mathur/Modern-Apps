package com.vayunmathur.recorder.domain

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pure unit tests for [Pcm16kMonoResampler]. */
class PcmResamplerTest {
    @Test
    fun mono16kFastPathPassesBytesThroughAcrossOddReadBoundaries() {
        val samples = ShortArray(300) { i -> ((i - 150) * 150).toShort() }
        val input = shortsToLeBytes(samples)
        val resampler = Pcm16kMonoResampler(16_000, 1, PcmSampleFormat.PCM_16BIT)
        val out = ByteArrayOutputStream()

        var pos = 0
        var count = 0
        while (pos < input.size) {
            val len = minOf(17, input.size - pos)
            count += resampler.process(input.copyOfRange(pos, pos + len), len, out)
            pos += len
        }
        assertEquals(samples.size, count)
        assertContentEquals(input, out.toByteArray())
    }

    @Test
    fun downsamples44100StereoTo16000MonoConsistentlyAcrossChunkedBuffers() {
        val srcRate = 44_100
        val frames = srcRate // 1 second
        val stereo = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * i / srcRate) * 10_000.0).toInt().toShort()
            stereo.putShort(s)
            stereo.putShort(s)
        }
        val raw = stereo.array()

        val wholeOut = ByteArrayOutputStream()
        val wholeCount = Pcm16kMonoResampler(srcRate, 2, PcmSampleFormat.PCM_16BIT).process(raw, raw.size, wholeOut)

        val chunkedOut = ByteArrayOutputStream()
        val chunkedResampler = Pcm16kMonoResampler(srcRate, 2, PcmSampleFormat.PCM_16BIT)
        var pos = 0
        var chunkedCount = 0
        while (pos < raw.size) {
            val len = minOf(4_097, raw.size - pos)
            chunkedCount += chunkedResampler.process(raw.copyOfRange(pos, pos + len), len, chunkedOut)
            pos += len
        }

        assertTrue(abs(wholeCount - 16_000) <= 2, "expected ~16000 samples, got $wholeCount")
        assertEquals(wholeCount, chunkedCount)

        val shorts = leBytesToShorts(chunkedOut.toByteArray())
        val rms = rmsOf(shorts)
        assertTrue(rms in 6_200.0..7_500.0, "expected ~7071 RMS for 10000-peak sine, got $rms")
    }

    @Test
    fun supports8BitFloatAndFormatReset() {
        val resampler = Pcm16kMonoResampler(8_000, 1, PcmSampleFormat.PCM_8BIT)
        val out8 = ByteArrayOutputStream()
        val count8 = resampler.process(byteArrayOf(128.toByte(), 255.toByte(), 0.toByte(), 128.toByte()), 4, out8)
        assertEquals(8, count8) // 8 kHz -> 16 kHz doubles sample count

        resampler.reset(16_000, 1, PcmSampleFormat.PCM_FLOAT)
        val floatBytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        floatBytes.putFloat(0.25f)
        floatBytes.putFloat(-0.25f)
        val outFloat = ByteArrayOutputStream()
        val countFloat = resampler.process(floatBytes.array(), 8, outFloat)
        assertEquals(2, countFloat)
        val decoded = leBytesToShorts(outFloat.toByteArray())
        assertTrue(abs(decoded[0] - 8_192) <= 2)
        assertTrue(abs(decoded[1] + 8_192) <= 2)
    }

    private fun shortsToLeBytes(samples: ShortArray): ByteArray {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }

    private fun leBytesToShorts(bytes: ByteArray): ShortArray {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(bytes.size / 2) { buf.short }
    }

    private fun rmsOf(samples: ShortArray): Double {
        var sum = 0.0
        for (s in samples) {
            val v = s.toDouble()
            sum += v * v
        }
        return sqrt(sum / samples.size.toDouble())
    }
}
