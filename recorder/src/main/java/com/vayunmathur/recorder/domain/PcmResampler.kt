package com.vayunmathur.recorder.domain

import java.io.OutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Sample encoding of decoded PCM frames before conversion to 16 kHz mono 16-bit LE PCM. */
enum class PcmSampleFormat {
    PCM_16BIT,
    PCM_8BIT,
    PCM_FLOAT,
}

/**
 * Pure streaming converter from decoded PCM frames into 16 kHz mono signed 16-bit little-endian
 * PCM suitable for `RecognizerIntent.EXTRA_AUDIO_SOURCE`. Maintains fractional phase across
 * decoder output buffers so frame boundaries never introduce clicks or timing drift.
 */
class Pcm16kMonoResampler(
    sampleRate: Int,
    channelCount: Int,
    format: PcmSampleFormat,
) {
    private var sampleRate: Int = 16_000
    private var channelCount: Int = 1
    private var format: PcmSampleFormat = PcmSampleFormat.PCM_16BIT
    private var bytesPerSample: Int = BYTES_PCM_16
    private var bytesPerFrame: Int = BYTES_PCM_16
    private var step: Double = 1.0
    private var pending = ByteArray(BYTES_PCM_16)
    private var pendingCount = 0
    private var inputFramesSeen = 0L
    private var outputFramesEmitted = 0L
    private var hasPreviousSample = false
    private var previousSample = 0.0

    init {
        reset(sampleRate, channelCount, format)
    }

    /** Updates input format (e.g. when `MediaCodec` emits `INFO_OUTPUT_FORMAT_CHANGED`). */
    fun reset(
        sampleRate: Int,
        channelCount: Int,
        format: PcmSampleFormat,
    ) {
        require(sampleRate > 0) { "sampleRate must be positive: $sampleRate" }
        require(channelCount > 0) { "channelCount must be positive: $channelCount" }
        this.sampleRate = sampleRate
        this.channelCount = channelCount
        this.format = format
        this.bytesPerSample =
            when (format) {
                PcmSampleFormat.PCM_8BIT -> BYTES_PCM_8
                PcmSampleFormat.PCM_16BIT -> BYTES_PCM_16
                PcmSampleFormat.PCM_FLOAT -> BYTES_PCM_FLOAT
            }
        this.bytesPerFrame = bytesPerSample * channelCount
        this.step = sampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        this.pending = ByteArray(bytesPerFrame)
        this.pendingCount = 0
        this.inputFramesSeen = 0L
        this.outputFramesEmitted = 0L
        this.hasPreviousSample = false
        this.previousSample = 0.0
    }

    /**
     * Converts [length] bytes from [input] and writes 16 kHz mono 16-bit LE PCM to [output].
     * Returns the number of 16 kHz mono output samples written.
     */
    fun process(
        input: ByteArray,
        length: Int,
        output: OutputStream,
    ): Int {
        if (length <= 0) return 0
        val combined = prependPending(input, length)
        val frameCount = combined.size / bytesPerFrame
        val consumedBytes = frameCount * bytesPerFrame
        pendingCount = combined.size - consumedBytes
        if (pendingCount > 0) {
            System.arraycopy(combined, consumedBytes, pending, 0, pendingCount)
        }
        if (frameCount == 0) return 0

        if (sampleRate == TARGET_SAMPLE_RATE &&
            channelCount == 1 &&
            format == PcmSampleFormat.PCM_16BIT
        ) {
            output.write(combined, 0, consumedBytes)
            return frameCount
        }

        val mono = decodeToMono(combined, frameCount)
        return writeResampled(mono, output)
    }

    private fun prependPending(
        input: ByteArray,
        length: Int,
    ): ByteArray {
        if (pendingCount == 0) {
            return if (length == input.size) input else input.copyOf(length)
        }
        val merged = ByteArray(pendingCount + length)
        System.arraycopy(pending, 0, merged, 0, pendingCount)
        System.arraycopy(input, 0, merged, pendingCount, length)
        pendingCount = 0
        return merged
    }

    private fun decodeToMono(
        bytes: ByteArray,
        frameCount: Int,
    ): DoubleArray {
        val out = DoubleArray(frameCount)
        val invChannels = 1.0 / channelCount.toDouble()
        for (frame in 0 until frameCount) {
            var sum = 0.0
            val base = frame * bytesPerFrame
            for (ch in 0 until channelCount) {
                sum += readSample(bytes, base + ch * bytesPerSample)
            }
            out[frame] = sum * invChannels
        }
        return out
    }

    private fun readSample(
        bytes: ByteArray,
        offset: Int,
    ): Double =
        when (format) {
            PcmSampleFormat.PCM_8BIT -> {
                val unsigned = bytes[offset].toInt() and BYTE_MASK
                ((unsigned - PCM8_ZERO_POINT) shl BITS_PER_BYTE).toDouble()
            }
            PcmSampleFormat.PCM_16BIT -> {
                val lo = bytes[offset].toInt() and BYTE_MASK
                val hi = bytes[offset + 1].toInt()
                ((hi shl BITS_PER_BYTE) or lo).toShort().toDouble()
            }
            PcmSampleFormat.PCM_FLOAT -> {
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
        }

    private fun writeResampled(
        mono: DoubleArray,
        output: OutputStream,
    ): Int {
        val n = mono.size
        if (n == 0) return 0
        if (!hasPreviousSample) {
            previousSample = mono[0]
            hasPreviousSample = true
        }
        val nextInputTotal = inputFramesSeen + n.toLong()
        val limitNumerator = nextInputTotal * TARGET_SAMPLE_RATE.toLong()
        val rateLong = sampleRate.toLong()
        val estimatedSamples =
            ((limitNumerator - outputFramesEmitted * rateLong + rateLong - 1L) / rateLong)
                .toInt()
                .coerceAtLeast(0)
        val outBytes = ByteArray(estimatedSamples * BYTES_PCM_16)
        var outSamples = 0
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
            val pcm16 = sample.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val bytePos = outSamples * BYTES_PCM_16
            outBytes[bytePos] = (pcm16 and BYTE_MASK).toByte()
            outBytes[bytePos + 1] = ((pcm16 shr BITS_PER_BYTE) and BYTE_MASK).toByte()
            outSamples++
            outputFramesEmitted++
        }
        inputFramesSeen = nextInputTotal
        previousSample = mono[n - 1]
        if (outSamples > 0) {
            output.write(outBytes, 0, outSamples * BYTES_PCM_16)
        }
        return outSamples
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

    private fun sampleBoxAverage(
        mono: DoubleArray,
        pos: Double,
        window: Double,
    ): Double {
        val half = window * 0.5
        val start = floor(pos - half).toInt().coerceAtLeast(-1)
        val end = ceil(pos + half).toInt().coerceAtMost(mono.size - 1)
        var sum = 0.0
        var count = 0
        for (i in start..end) {
            sum += if (i < 0) previousSample else mono[i]
            count++
        }
        return if (count > 0) sum / count.toDouble() else mono[0]
    }

    /** Constants for 16 kHz mono signed 16-bit PCM output. */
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
    }
}
