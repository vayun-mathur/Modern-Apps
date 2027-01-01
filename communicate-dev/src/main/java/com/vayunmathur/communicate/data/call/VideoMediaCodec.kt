package com.vayunmathur.communicate.data.call

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.SystemClock
import android.view.Surface
import com.vayunmathur.library.log.Log
import kotlin.math.abs

/**
 * Hardware Android `MediaCodec` video encoder (`video/avc` H.264 Constrained Baseline / Baseline or
 * `video/x-vnd.on2.vp8`) consuming a zero-copy input [Surface] (`createInputSurface()`).
 *
 * Reusable across Camera2 video calls (WhatsApp / Signal 1:1) and `MediaProjection` screen share
 * (`VirtualDisplay` renders directly onto [inputSurface] with zero CPU/GL copies).
 */
class VideoMediaEncoder(
    val width: Int = DEFAULT_WIDTH,
    val height: Int = DEFAULT_HEIGHT,
    val fps: Int = DEFAULT_FPS,
    val videoCodec: Int = CommunicateRtcNative.VIDEO_CODEC_H264,
) {
    /** One encoded video access unit drained from [MediaCodec]. */
    data class EncodedVideoFrame(
        val data: ByteArray,
        val timestamp90kHz: Long,
        val isKeyframe: Boolean,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EncodedVideoFrame) return false
            return timestamp90kHz == other.timestamp90kHz &&
                isKeyframe == other.isKeyframe &&
                data.contentEquals(other.data)
        }

        override fun hashCode(): Int {
            var result = data.contentHashCode()
            result = 31 * result + timestamp90kHz.hashCode()
            result = 31 * result + isKeyframe.hashCode()
            return result
        }
    }

    private val lock = Any()
    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private var cachedCodecConfig: ByteArray? = null
    private var lastAppliedBitrateBps: Int = INITIAL_BITRATE_BPS
    private var lastBitrateUpdateMs: Long = 0L

    /** Zero-copy input [Surface] fed by Camera2 or `MediaProjection` `VirtualDisplay`. */
    @Volatile
    var inputSurface: Surface? = null
        private set

    /** Configure and start the hardware encoder. Returns false cleanly when unavailable. */
    fun start(): Boolean = synchronized(lock) {
        if (codec != null && inputSurface != null) return true
        val mime = mimeForCodec(videoCodec)
        return try {
            val enc = MediaCodec.createEncoderByType(mime)
            configureWithFallback(enc, mime)
            val surface = enc.createInputSurface()
            enc.start()
            codec = enc
            inputSurface = surface
            cachedCodecConfig = null
            lastAppliedBitrateBps = INITIAL_BITRATE_BPS
            lastBitrateUpdateMs = SystemClock.elapsedRealtime()
            true
        } catch (expected: Throwable) {
            Log.error(TAG, "Video encoder start failed (mime=$mime ${width}x$height)", expected)
            closeLocked()
            false
        }
    }

    /** Trigger an immediate IDR / intra sync frame in response to incoming RTCP PLI/FIR. */
    fun requestSyncFrame() {
        synchronized(lock) {
            val enc = codec ?: return
            val params = Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }
            runCatching { enc.setParameters(params) }
        }
    }

    /** Apply BWE egress bitrate estimate at ~1 Hz, clamped to `150 kbps .. 2.5 Mbps`. */
    fun updateBitrateIfDue(estimatedBps: Long, nowMs: Long = SystemClock.elapsedRealtime()): Boolean =
        synchronized(lock) {
            val enc = codec ?: return false
            val target = selectAdaptiveBitrate(
                estimatedBps = estimatedBps,
                lastAppliedBps = lastAppliedBitrateBps,
                elapsedMs = nowMs - lastBitrateUpdateMs,
            ) ?: return false
            val params = Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, target) }
            val ok = runCatching { enc.setParameters(params) }.isSuccess
            if (ok) {
                lastAppliedBitrateBps = target
                lastBitrateUpdateMs = nowMs
            }
            ok
        }

    /**
     * Drain one encoded access unit from the encoder. Caches `BUFFER_FLAG_CODEC_CONFIG` (SPS/PPS)
     * and re-prepends it before every H.264 IDR keyframe so late-joining or loss-recovering peers
     * can always decode cleanly.
     */
    fun drainEncodedFrame(timeoutUs: Long = DRAIN_TIMEOUT_US): EncodedVideoFrame? = synchronized(lock) {
        val enc = codec ?: return null
        for (ignored in 0 until MAX_DRAIN_ITERS) {
            val outIdx = runCatching { enc.dequeueOutputBuffer(bufferInfo, timeoutUs) }.getOrDefault(-1)
            if (outIdx < 0) return null
            val outBuf = enc.getOutputBuffer(outIdx)
            val flags = bufferInfo.flags
            val isConfig = (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
            val isKey = (flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
            val ptsUs = bufferInfo.presentationTimeUs
            val bytes = if (outBuf != null && bufferInfo.size > 0) {
                ByteArray(bufferInfo.size).also { dst ->
                    outBuf.position(bufferInfo.offset)
                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                    outBuf.get(dst)
                }
            } else {
                null
            }
            runCatching { enc.releaseOutputBuffer(outIdx, false) }
            if (bytes == null) continue
            if (isConfig) {
                cachedCodecConfig = bytes
                continue
            }
            val payload = if (videoCodec == CommunicateRtcNative.VIDEO_CODEC_H264) {
                prependCodecConfigIfNeeded(bytes, cachedCodecConfig, isKey)
            } else {
                bytes
            }
            val ts90k = (ptsUs.coerceAtLeast(0L) * RTP_CLOCK_KHZ) / US_PER_MS
            return EncodedVideoFrame(data = payload, timestamp90kHz = ts90k, isKeyframe = isKey)
        }
        return null
    }

    fun close() = synchronized(lock) { closeLocked() }

    private fun closeLocked() {
        val enc = codec
        val surface = inputSurface
        codec = null
        inputSurface = null
        cachedCodecConfig = null
        if (enc != null) {
            runCatching { enc.stop() }
            runCatching { enc.release() }
        }
        if (surface != null) {
            runCatching { surface.release() }
        }
    }

    private fun configureWithFallback(enc: MediaCodec, mime: String) {
        val primary = buildFormat(mime, includeProfile = true)
        val configured = runCatching {
            enc.configure(primary, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }.isSuccess
        if (!configured) {
            enc.configure(buildFormat(mime, includeProfile = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
    }

    private fun buildFormat(mime: String, includeProfile: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, INITIAL_BITRATE_BPS)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEYFRAME_INTERVAL_SEC)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            if (includeProfile && mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
            }
        }

    companion object {
        private const val TAG = "VideoMediaEncoder"
        const val DEFAULT_WIDTH = 1280
        const val DEFAULT_HEIGHT = 720
        const val DEFAULT_FPS = 30
        const val MIN_BITRATE_BPS = 150_000
        const val MAX_BITRATE_BPS = 2_500_000
        const val INITIAL_BITRATE_BPS = 1_000_000
        const val BITRATE_UPDATE_INTERVAL_MS = 1_000L
        private const val BITRATE_CHANGE_RATIO = 0.10
        private const val KEYFRAME_INTERVAL_SEC = 2
        private const val DRAIN_TIMEOUT_US = 10_000L
        private const val MAX_DRAIN_ITERS = 4
        private const val RTP_CLOCK_KHZ = 90L
        private const val US_PER_MS = 1_000L
        private const val NALU_TYPE_MASK = 0x1F
        private const val NALU_SPS = 7

        internal fun mimeForCodec(videoCodec: Int): String = when (videoCodec) {
            CommunicateRtcNative.VIDEO_CODEC_VP8 -> MediaFormat.MIMETYPE_VIDEO_VP8
            else -> MediaFormat.MIMETYPE_VIDEO_AVC
        }

        /**
         * Prepend cached Annex-B SPS/PPS [codecConfig] before an H.264 IDR keyframe unless the
         * frame already starts with an SPS NALU (type 7).
         */
        fun prependCodecConfigIfNeeded(
            frame: ByteArray,
            codecConfig: ByteArray?,
            isKeyframe: Boolean,
        ): ByteArray {
            if (!isKeyframe || codecConfig == null || codecConfig.isEmpty()) return frame
            if (startsWithSpsNalu(frame)) return frame
            val combined = ByteArray(codecConfig.size + frame.size)
            codecConfig.copyInto(combined, destinationOffset = 0)
            frame.copyInto(combined, destinationOffset = codecConfig.size)
            return combined
        }

        /**
         * Compute the next throttled encoder bitrate target in bps, or null when no update is due
         * (invalid estimate, <1 Hz since previous update, or <10% change).
         */
        fun selectAdaptiveBitrate(estimatedBps: Long, lastAppliedBps: Int, elapsedMs: Long): Int? {
            if (estimatedBps <= 0L || elapsedMs < BITRATE_UPDATE_INTERVAL_MS) return null
            val clamped = estimatedBps.coerceIn(MIN_BITRATE_BPS.toLong(), MAX_BITRATE_BPS.toLong()).toInt()
            val delta = abs(clamped - lastAppliedBps)
            val threshold = (lastAppliedBps * BITRATE_CHANGE_RATIO).toInt().coerceAtLeast(1)
            return if (delta >= threshold) clamped else null
        }

        private fun startsWithSpsNalu(bytes: ByteArray): Boolean {
            if (bytes.size >= 5 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
                bytes[2] == 0.toByte() && bytes[3] == 1.toByte()
            ) {
                return (bytes[4].toInt() and NALU_TYPE_MASK) == NALU_SPS
            }
            if (bytes.size >= 4 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
                bytes[2] == 1.toByte()
            ) {
                return (bytes[3].toInt() and NALU_TYPE_MASK) == NALU_SPS
            }
            return false
        }
    }
}

/**
 * Hardware Android `MediaCodec` video decoder (`video/avc` or `video/x-vnd.on2.vp8`) configured
 * directly onto a parcelled output [Surface] (`SurfaceView`) — zero `EglBase`, zero `EglRenderer`,
 * zero GL context sharing.
 */
class VideoMediaDecoder(
    private val width: Int = VideoMediaEncoder.DEFAULT_WIDTH,
    private val height: Int = VideoMediaEncoder.DEFAULT_HEIGHT,
    private val onKeyframeNeeded: () -> Unit = {},
) {
    private val lock = Any()
    private var codec: MediaCodec? = null
    private var activeCodecType: Int = CommunicateRtcNative.VIDEO_CODEC_UNKNOWN
    private var outputSurface: Surface? = null
    private var awaitingKeyframe = true
    private val bufferInfo = MediaCodec.BufferInfo()

    /** Attach or replace the parcelled output [Surface]; null tears down the active decoder. */
    fun attachSurface(surface: Surface?) {
        synchronized(lock) {
            if (outputSurface === surface) return
            stopCodecLocked()
            outputSurface = surface
            awaitingKeyframe = true
            if (surface != null && surface.isValid) {
                onKeyframeNeeded()
            }
        }
    }

    /** Decode one assembled video frame directly onto the attached output [Surface]. */
    fun decodeFrame(frame: CommunicateRtcNative.PulledVideoFrame): Boolean = synchronized(lock) {
        val surface = outputSurface ?: return false
        if (!surface.isValid || frame.data.isEmpty()) return false
        if (awaitingKeyframe && !frame.isKeyframe) {
            onKeyframeNeeded()
            return false
        }
        val dec = ensureDecoderLocked(frame.codec, surface) ?: return false
        val inIdx = runCatching { dec.dequeueInputBuffer(CODEC_TIMEOUT_US) }.getOrDefault(-1)
        if (inIdx < 0) return false
        val inBuf = dec.getInputBuffer(inIdx) ?: return false
        inBuf.clear()
        val count = frame.data.size.coerceAtMost(inBuf.remaining())
        inBuf.put(frame.data, 0, count)
        val ptsUs = (frame.timestamp90kHz.coerceAtLeast(0L) * US_PER_MS) / RTP_CLOCK_KHZ
        val flags = if (frame.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        val queued = runCatching { dec.queueInputBuffer(inIdx, 0, count, ptsUs, flags) }.isSuccess
        if (!queued) {
            stopCodecLocked()
            awaitingKeyframe = true
            onKeyframeNeeded()
            return false
        }
        awaitingKeyframe = false
        drainToSurfaceLocked(dec)
        true
    }

    fun close() = synchronized(lock) {
        stopCodecLocked()
        outputSurface = null
    }

    private fun ensureDecoderLocked(videoCodec: Int, surface: Surface): MediaCodec? {
        if (codec != null && activeCodecType == videoCodec) return codec
        stopCodecLocked()
        val mime = VideoMediaEncoder.mimeForCodec(videoCodec)
        return try {
            val format = MediaFormat.createVideoFormat(mime, width, height)
            val dec = MediaCodec.createDecoderByType(mime)
            dec.configure(format, surface, null, 0)
            dec.start()
            codec = dec
            activeCodecType = videoCodec
            dec
        } catch (expected: Throwable) {
            Log.error(TAG, "Video decoder start failed (mime=$mime)", expected)
            stopCodecLocked()
            null
        }
    }

    private fun drainToSurfaceLocked(dec: MediaCodec) {
        for (ignored in 0 until MAX_DRAIN_ITERS) {
            val outIdx = runCatching { dec.dequeueOutputBuffer(bufferInfo, 0L) }.getOrDefault(-1)
            if (outIdx < 0) return
            runCatching { dec.releaseOutputBuffer(outIdx, true) }
        }
    }

    private fun stopCodecLocked() {
        val dec = codec
        codec = null
        activeCodecType = CommunicateRtcNative.VIDEO_CODEC_UNKNOWN
        if (dec != null) {
            runCatching { dec.stop() }
            runCatching { dec.release() }
        }
    }

    private companion object {
        private const val TAG = "VideoMediaDecoder"
        private const val CODEC_TIMEOUT_US = 5_000L
        private const val MAX_DRAIN_ITERS = 4
        private const val RTP_CLOCK_KHZ = 90L
        private const val US_PER_MS = 1_000L
    }
}
