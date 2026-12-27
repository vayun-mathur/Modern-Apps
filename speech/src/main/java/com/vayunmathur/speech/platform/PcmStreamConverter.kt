package com.vayunmathur.speech.platform

import android.media.AudioFormat
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Streaming converter from caller-supplied PCM (`EXTRA_AUDIO_SOURCE`) to 16 kHz mono signed
 * 16-bit samples for [WhisperEngine]. Preserves fractional resampling state and partial input
 * frames across arbitrary `read()` chunk sizes.
 */
internal class PcmStreamConverter(
    private val sampleRate: Int,
    private val channelCount: Int,
    private val encoding: Int,
) {
    private val bytesPerSample: Int =
        when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> BYTES_PCM_8
            AudioFormat.ENCODING_PCM_FLOAT -> BYTES_PCM_FLOAT
            else -> BYTES_PCM_16
        }
    private val bytesPerFrame: Int = bytesPerSample * channelCount
    private val step: Double = sampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()

    private val pending = ByteArray(bytesPerFrame)
    private var pendingCount = 0

    // Exact rational frame counters avoiding floating-point drift across arbitrary chunk boundaries.
    private var inputFramesSeen = 0L
    private var outputFramesEmitted = 0L
    private var hasPreviousSample = false
    private var previousSample = 0.0

    /** Converts [length] bytes from [buffer] into 16 kHz mono signed 16-bit samples. */
    fun process(
        buffer: ByteArray,
        length: Int,
    ): ShortArray {
        if (length <= 0) return ShortArray(0)
        val combined = prependPending(buffer, length)
        val frameCount = combined.size / bytesPerFrame
        val consumedBytes = frameCount * bytesPerFrame
        pendingCount = combined.size - consumedBytes
        if (pendingCount > 0) {
            System.arraycopy(combined, consumedBytes, pending, 0, pendingCount)
        }
        if (frameCount == 0) return ShortArray(0)

        if (sampleRate == TARGET_SAMPLE_RATE &&
            channelCount == 1 &&
            encoding == AudioFormat.ENCODING_PCM_16BIT
        ) {
            return decodeMono16Le(combined, frameCount)
        }

        val mono = decodeToMono(combined, frameCount)
        return resampleTo16k(mono)
    }

    private fun prependPending(
        buffer: ByteArray,
        length: Int,
    ): ByteArray {
        if (pendingCount == 0) {
            return if (length == buffer.size) buffer else buffer.copyOf(length)
        }
        val merged = ByteArray(pendingCount + length)
        System.arraycopy(pending, 0, merged, 0, pendingCount)
        System.arraycopy(buffer, 0, merged, pendingCount, length)
        pendingCount = 0
        return merged
    }

    private fun decodeMono16Le(
        bytes: ByteArray,
        frameCount: Int,
    ): ShortArray =
        ShortArray(frameCount) { i ->
            val offset = i * BYTES_PCM_16
            val lo = bytes[offset].toInt() and BYTE_MASK
            val hi = bytes[offset + 1].toInt()
            ((hi shl BITS_PER_BYTE) or lo).toShort()
        }

    private fun decodeToMono(
        bytes: ByteArray,
        frameCount: Int,
    ): DoubleArray {
        val out = DoubleArray(frameCount)
        val invChannels = 1.0 / channelCount.toDouble()
        for (frame in 0 until frameCount) {
            var sum = 0.0
            val frameBase = frame * bytesPerFrame
            for (ch in 0 until channelCount) {
                val offset = frameBase + ch * bytesPerSample
                sum += readSample(bytes, offset)
            }
            out[frame] = sum * invChannels
        }
        return out
    }

    private fun readSample(
        bytes: ByteArray,
        offset: Int,
    ): Double =
        when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> {
                val unsigned = bytes[offset].toInt() and BYTE_MASK
                ((unsigned - PCM8_ZERO_POINT) shl BITS_PER_BYTE).toDouble()
            }
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val bits =
                    (bytes[offset].toInt() and BYTE_MASK) or
                        ((bytes[offset + 1].toInt() and BYTE_MASK) shl BITS_PER_BYTE) or
                        ((bytes[offset + 2].toInt() and BYTE_MASK) shl SHIFT_16) or
                        ((bytes[offset + 3].toInt() and BYTE_MASK) shl SHIFT_24)
                val value = Float.fromBits(bits).toDouble()
                if (value.isFinite()) {
                    (value * PCM16_SCALE).coerceIn(PCM16_MIN, PCM16_MAX)
                } else {
                    0.0
                }
            }
            else -> {
                val lo = bytes[offset].toInt() and BYTE_MASK
                val hi = bytes[offset + 1].toInt()
                ((hi shl BITS_PER_BYTE) or lo).toShort().toDouble()
            }
        }

    private fun resampleTo16k(mono: DoubleArray): ShortArray {
        val n = mono.size
        if (n == 0) return ShortArray(0)
        if (!hasPreviousSample) {
            previousSample = mono[0]
            hasPreviousSample = true
        }
        val nextInputTotal = inputFramesSeen + n.toLong()
        val limitNumerator = nextInputTotal * TARGET_SAMPLE_RATE.toLong()
        val rateLong = sampleRate.toLong()
        val estimatedOut =
            ((limitNumerator - outputFramesEmitted * rateLong + rateLong - 1L) / rateLong)
                .toInt()
                .coerceAtLeast(0)
        val out = ShortArray(estimatedOut)
        var outCount = 0
        val useBoxFilter = step > 1.0
        while (outputFramesEmitted * rateLong < limitNumerator) {
            val pos =
                (outputFramesEmitted * rateLong).toDouble() / TARGET_SAMPLE_RATE.toDouble() -
                    inputFramesSeen.toDouble()
            val sample =
                if (useBoxFilter) {
                    sampleBoxAverage(mono, pos, step)
                } else {
                    sampleLinear(mono, pos)
                }
            out[outCount++] = sample.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            outputFramesEmitted++
        }
        inputFramesSeen = nextInputTotal
        previousSample = mono[n - 1]
        return if (outCount == out.size) out else out.copyOf(outCount)
    }

    private fun sampleLinear(
        mono: DoubleArray,
        pos: Double,
    ): Double {
        val idx = floor(pos).toInt()
        val frac = pos - idx.toDouble()
        val s0 = if (idx < 0) previousSample else mono[idx]
        val s1 = if (idx + 1 < mono.size) mono[idx + 1] else mono[mono.size - 1]
        return s0 + (s1 - s0) * frac
    }

    /** Averages the interval `[pos - halfStep, pos + halfStep]` to avoid aliasing on downsampling. */
    private fun sampleBoxAverage(
        mono: DoubleArray,
        pos: Double,
        window: Double,
    ): Double {
        val half = window * 0.5
        val start = (floor(pos - half).toInt()).coerceAtLeast(-1)
        val end = (ceil(pos + half).toInt()).coerceAtMost(mono.size - 1)
        var sum = 0.0
        var count = 0
        for (i in start..end) {
            sum += if (i < 0) previousSample else mono[i]
            count++
        }
        return if (count > 0) sum / count.toDouble() else mono[0]
    }

    /** Constants and pure chunk-splitting helpers for 16 kHz mono Whisper audio. */
    companion object {
        const val TARGET_SAMPLE_RATE = 16_000
        private const val BYTES_PCM_8 = 1
        private const val BYTES_PCM_16 = 2
        private const val BYTES_PCM_FLOAT = 4
        private const val BYTE_MASK = 0xFF
        private const val BITS_PER_BYTE = 8
        private const val SHIFT_16 = 16
        private const val SHIFT_24 = 24
        private const val PCM8_ZERO_POINT = 128
        private const val PCM16_SCALE = 32767.0
        private const val PCM16_MIN = -32768.0
        private const val PCM16_MAX = 32767.0
        private const val SPLIT_WINDOW_SAMPLES = 1_600 // 100 ms at 16 kHz

        /**
         * Picks the quietest 100 ms boundary in `[minSplit, maxSplit]` so long audio streams split
         * at a natural speech pause rather than mid-word.
         */
        fun findBestSplitIndex(
            samples: ShortArray,
            length: Int,
            minSplit: Int,
            maxSplit: Int,
        ): Int {
            val upper = min(length, maxSplit)
            if (upper <= minSplit) return upper
            var bestIndex = upper
            var bestEnergy = Double.MAX_VALUE
            var pos = minSplit
            while (pos + SPLIT_WINDOW_SAMPLES <= upper) {
                val energy = windowRms(samples, pos, SPLIT_WINDOW_SAMPLES)
                if (energy < bestEnergy) {
                    bestEnergy = energy
                    bestIndex = pos + SPLIT_WINDOW_SAMPLES / 2
                }
                pos += SPLIT_WINDOW_SAMPLES
            }
            return bestIndex
        }

        /** Root-mean-square amplitude over `[offset, offset + count)`. */
        fun windowRms(
            samples: ShortArray,
            offset: Int,
            count: Int,
        ): Double {
            if (count <= 0) return 0.0
            var sum = 0.0
            for (i in offset until offset + count) {
                val v = samples[i].toDouble()
                sum += v * v
            }
            return sqrt(sum / count.toDouble())
        }
    }
}
