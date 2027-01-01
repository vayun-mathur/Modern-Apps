package com.vayunmathur.communicate.data.call

import android.media.MediaCodec
import android.media.MediaFormat
import com.vayunmathur.library.log.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Android OS `MediaCodec` (`audio/opus`, guaranteed API 29+) 48 kHz mono encoder & decoder for
 * raw RFC 7587 RTP Opus packets, paired with smooth fade-out PCM packet-loss concealment (PLC).
 */
internal class OpusMediaCodec {

    private var encoder: MediaCodec? = null
    private var decoder: MediaCodec? = null
    private val encInfo = MediaCodec.BufferInfo()
    private val decInfo = MediaCodec.BufferInfo()
    private var encPtsUs = 0L
    private var decPtsUs = 0L

    private var lastDecodedPcm = ShortArray(FRAME_SAMPLES_48K)
    private var consecutiveLosses = 0

    /** Initialize both encoder and decoder. Returns false cleanly when `MediaCodec` is unavailable. */
    fun start(): Boolean {
        if (encoder != null && decoder != null) return true
        return try {
            val encFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_OPUS,
                SAMPLE_RATE_HZ,
                CHANNEL_COUNT,
            ).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, OPUS_BITRATE_BPS)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_BYTES_48K * 2)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            enc.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()

            val decFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_OPUS,
                SAMPLE_RATE_HZ,
                CHANNEL_COUNT,
            ).apply {
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_OPUS_PACKET_BYTES)
                setByteBuffer("csd-0", ByteBuffer.wrap(buildOpusHead()))
                setByteBuffer("csd-1", leLongBuffer(OPUS_PRE_SKIP_NS))
                setByteBuffer("csd-2", leLongBuffer(OPUS_SEEK_PREROLL_NS))
            }
            val dec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            dec.configure(decFormat, null, null, 0)
            dec.start()

            encoder = enc
            decoder = dec
            true
        } catch (expected: Throwable) {
            Log.error(TAG, "Opus MediaCodec start failed", expected)
            close()
            false
        }
    }

    /** Encode one 20 ms 48 kHz mono 16-bit LE PCM frame (1920 bytes) into a raw Opus RTP packet. */
    fun encodeFrame(pcm48Le: ByteArray): ByteArray? {
        val enc = encoder ?: return null
        val inIdx = enc.dequeueInputBuffer(CODEC_TIMEOUT_US)
        if (inIdx >= 0) {
            val inBuf = enc.getInputBuffer(inIdx)
            if (inBuf != null) {
                inBuf.clear()
                val count = pcm48Le.size.coerceAtMost(inBuf.remaining())
                inBuf.put(pcm48Le, 0, count)
                enc.queueInputBuffer(inIdx, 0, count, encPtsUs, 0)
                encPtsUs += FRAME_DURATION_US
            }
        }
        return drainOnePacket(enc, encInfo, skipCodecConfig = true)
    }

    /** Decode one raw RFC 7587 Opus RTP packet into 48 kHz mono 16-bit LE PCM bytes. */
    fun decodeFrame(opusPacket: ByteArray): ByteArray? {
        val dec = decoder ?: return null
        val inIdx = dec.dequeueInputBuffer(CODEC_TIMEOUT_US)
        if (inIdx >= 0) {
            val inBuf = dec.getInputBuffer(inIdx)
            if (inBuf != null) {
                inBuf.clear()
                val count = opusPacket.size.coerceAtMost(inBuf.remaining())
                inBuf.put(opusPacket, 0, count)
                dec.queueInputBuffer(inIdx, 0, count, decPtsUs, 0)
                decPtsUs += FRAME_DURATION_US
            }
        }
        val decoded = drainOnePacket(dec, decInfo, skipCodecConfig = false)
        if (decoded != null && decoded.size >= 2) {
            rememberValidPcm(decoded)
        }
        return decoded
    }

    /** Synthesize a smooth fade-out 20 ms concealment frame on missing Opus packets. */
    fun concealMissingFrame(): ByteArray {
        consecutiveLosses++
        if (consecutiveLosses > MAX_PLC_FRAMES) {
            return ByteArray(FRAME_BYTES_48K)
        }
        val gainStart = PLC_DECAY.pow(consecutiveLosses - 1)
        val gainEnd = gainStart * PLC_DECAY
        val samples = lastDecodedPcm
        val denom = samples.size.coerceAtLeast(1).toDouble()
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val gain = gainStart + (gainEnd - gainStart) * (i / denom)
            val scaled = (samples[i] * gain).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = (scaled and BYTE_MASK).toByte()
            out[i * 2 + 1] = ((scaled ushr BITS_PER_BYTE) and BYTE_MASK).toByte()
        }
        return out
    }

    fun close() {
        encoder?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        decoder?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        encoder = null
        decoder = null
    }

    private fun drainOnePacket(
        codec: MediaCodec,
        info: MediaCodec.BufferInfo,
        skipCodecConfig: Boolean,
    ): ByteArray? {
        for (ignored in 0 until MAX_DRAIN_ITERS) {
            val outIdx = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
            if (outIdx < 0) return null
            val outBuf = codec.getOutputBuffer(outIdx)
            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
            val shouldEmit = outBuf != null && info.size > 0
            val bytes = if (shouldEmit && !(skipCodecConfig && isConfig)) {
                ByteArray(info.size).also { dst ->
                    outBuf.position(info.offset)
                    outBuf.limit(info.offset + info.size)
                    outBuf.get(dst)
                }
            } else {
                null
            }
            codec.releaseOutputBuffer(outIdx, false)
            if (bytes != null) return bytes
        }
        return null
    }

    private fun rememberValidPcm(pcmLe: ByteArray) {
        val count = (pcmLe.size / 2).coerceAtMost(FRAME_SAMPLES_48K)
        if (lastDecodedPcm.size != count) {
            lastDecodedPcm = ShortArray(count)
        }
        for (i in 0 until count) {
            val lo = pcmLe[i * 2].toInt() and BYTE_MASK
            val hi = pcmLe[i * 2 + 1].toInt()
            lastDecodedPcm[i] = ((hi shl BITS_PER_BYTE) or lo).toShort()
        }
        consecutiveLosses = 0
    }

    internal companion object {
        private const val TAG = "OpusMediaCodec"
        const val SAMPLE_RATE_HZ = 48_000
        const val CHANNEL_COUNT = 1
        const val FRAME_SAMPLES_48K = 960
        const val FRAME_BYTES_48K = FRAME_SAMPLES_48K * 2
        private const val OPUS_BITRATE_BPS = 28_000
        private const val MAX_OPUS_PACKET_BYTES = 4096
        private const val FRAME_DURATION_US = 20_000L
        private const val CODEC_TIMEOUT_US = 5_000L
        private const val MAX_DRAIN_ITERS = 4
        private const val OPUS_HEAD_LEN = 19
        private const val OPUS_PRE_SKIP_SAMPLES = 312
        private const val OPUS_PRE_SKIP_NS = 6_500_000L
        private const val OPUS_SEEK_PREROLL_NS = 80_000_000L
        private const val MAX_PLC_FRAMES = 5
        private const val PLC_DECAY = 0.75
        private const val BYTE_MASK = 0xFF
        private const val BITS_PER_BYTE = 8

        /**
         * Build the 19-byte RFC 7845 `OpusHead` CSD-0 header required by Android's `audio/opus`
         * `MediaCodec` decoder (48 kHz mono, 312-sample pre-skip, 0 dB gain, mapping family 0).
         */
        internal fun buildOpusHead(): ByteArray = ByteBuffer.allocate(OPUS_HEAD_LEN)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put("OpusHead".toByteArray(Charsets.US_ASCII))
            .put(1.toByte()) // version
            .put(CHANNEL_COUNT.toByte())
            .putShort(OPUS_PRE_SKIP_SAMPLES.toShort())
            .putInt(SAMPLE_RATE_HZ)
            .putShort(0) // output gain
            .put(0.toByte()) // channel mapping family
            .array()

        private fun leLongBuffer(value: Long): ByteBuffer = ByteBuffer.allocate(Long.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(value)
            .apply { rewind() }
    }
}
