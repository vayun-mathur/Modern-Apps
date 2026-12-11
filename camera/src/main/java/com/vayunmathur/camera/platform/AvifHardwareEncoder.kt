package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import com.vayunmathur.camera.domain.ArgbToI420Converter
import com.vayunmathur.camera.domain.AvifTileGrid
import com.vayunmathur.camera.domain.AvifTilePlan
import com.vayunmathur.camera.domain.YuvPlane
import com.vayunmathur.library.log.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * OS-MediaCodec AVIF still encoder (zero bundled software encoders).
 *
 * Uses the highest-ranked OS encoder discovered by [AvifCodecProbe]:
 * - `image/avif` for single-image SDR stills, post-muxing EXIF (and optional
 *   Motion Photo) via [StitchNative.muxAvifExif] / [StitchNative.muxAvifMotionPhoto].
 * - `video/av01` (primary path on Pixel 9 Pro XL via `c2.google.av1.encoder`,
 *   with OS `c2.android.av1.encoder` fallback): plans uniform tiles via
 *   [AvifTileGrid.plan], encodes all tiles as full-range BT.709 intra keyframes
 *   on one [MediaCodec] instance, optionally encodes a grayscale Ultra HDR gain
 *   map as 1 AV1 keyframe, and wraps everything into a single-pass AVIF via
 *   [StitchNative.muxAvifStill].
 *
 * Every failure returns null so [StillEncoder] falls back cleanly to OS JPEG
 * (or JPEG_R for Ultra HDR). Blocking: call off the main thread.
 */
internal object AvifHardwareEncoder {

    private const val TIMEOUT_US = 10_000L
    private const val DEADLINE_MS = 20_000L
    private const val FRAME_RATE = 30
    private const val FRAME_INTERVAL_US = 33_333L
    private const val YUV420_NUMERATOR = 3
    private const val YUV420_DENOMINATOR = 2
    private const val VBR_BITS_PER_PIXEL = 24L
    private const val VBR_MIN_BITRATE = 25_000_000L
    private const val QP_I_MIN = 8
    private const val QP_I_MAX = 24
    private const val QUALITY_MIN = 1
    private const val QUALITY_MAX = 100
    private const val DEFAULT_CQ_QUALITY = 90

    /** True when an OS AVIF/AV1 encoder and the native AVIF muxer are available. */
    fun isAvailable(): Boolean = AvifCodecProbe.isAvifEncodingAvailable()

    /**
     * Encodes [bitmap] to AVIF with [exifTiff] (and optional [gainMap] /
     * Motion Photo [motionXmp] + [motionMp4]) via OS [MediaCodec], or null on
     * any unavailability or failure.
     */
    fun encode(
        bitmap: Bitmap,
        exifTiff: ByteArray,
        quality: Float,
        gainMap: GainMapFrame? = null,
        motionXmp: ByteArray? = null,
        motionMp4: ByteArray? = null,
    ): ByteArray? {
        if (!StitchNative.isAvailable || exifTiff.isEmpty()) return null
        if (bitmap.width <= 0 || bitmap.height <= 0) return null
        val best = AvifCodecProbe.bestEncoder() ?: return null
        if (best.mimeType.equals(AVIF_IMAGE_MIME, ignoreCase = true) && gainMap == null) {
            encodeViaImageAvif(best, bitmap, exifTiff, quality, motionXmp, motionMp4)?.let { return it }
        }
        val videoCaps = if (best.mimeType.equals(AV1_VIDEO_MIME, ignoreCase = true)) {
            best
        } else {
            AvifCodecProbe.videoAv1Encoder()
        } ?: return null
        return encodeViaVideoAv1(videoCaps, bitmap, exifTiff, quality, gainMap, motionXmp, motionMp4)
    }

    /** Single-image `image/avif` MediaCodec path + native EXIF (and optional Motion Photo) mux. */
    private fun encodeViaImageAvif(
        caps: AvifEncoderCapabilities,
        bitmap: Bitmap,
        exifTiff: ByteArray,
        quality: Float,
        motionXmp: ByteArray?,
        motionMp4: ByteArray?,
    ): ByteArray? {
        val width = bitmap.width
        val height = bitmap.height
        val validSize = width % 2 == 0 && height % 2 == 0 &&
            width in caps.minWidth..caps.maxWidth && height in caps.minHeight..caps.maxHeight
        if (!validSize) return null

        val started = SystemClock.elapsedRealtime()
        val raw = runCodecCatching("OS image/avif encode failed") {
            runImageAvifCodec(caps.codecName, bitmap, width, height, quality)
        } ?: return null
        if (!isAvifContainer(raw)) {
            Log.status("StillEncoder", "OS image/avif output is not a valid AVIF container")
            return null
        }
        val withExif = muxExifSafe(raw, exifTiff) ?: return null
        val finalBytes = if (motionXmp != null && motionMp4 != null) {
            muxMotionSafe(withExif, motionXmp, motionMp4) ?: withExif
        } else {
            withExif
        }
        Log.debug(
            "StillSave",
            "avifOsEncodeMs=${SystemClock.elapsedRealtime() - started} " +
                "codec=${caps.codecName} hw=${caps.isHardware} mime=$AVIF_IMAGE_MIME " +
                "${width}x$height bytes=${finalBytes.size}",
        )
        return finalBytes
    }

    private data class EncodedGainMap(val bitstream: ByteArray, val width: Int, val height: Int)

    /** Primary OS `video/av01` path: tiled intra keyframes + optional gain map + single-pass mux. */
    @Suppress("LongParameterList")
    private fun encodeViaVideoAv1(
        caps: AvifEncoderCapabilities,
        bitmap: Bitmap,
        exifTiff: ByteArray,
        quality: Float,
        gainMap: GainMapFrame?,
        motionXmp: ByteArray?,
        motionMp4: ByteArray?,
    ): ByteArray? {
        val width = bitmap.width
        val height = bitmap.height
        val plan = AvifTileGrid.plan(width, height, caps.toLimits()) ?: run {
            Log.status("StillEncoder", "Could not plan AVIF tile grid for ${width}x$height on ${caps.codecName}")
            return null
        }
        val started = SystemClock.elapsedRealtime()
        val tilePackets = runCodecCatching("OS video/av01 tile encode failed on ${caps.codecName}") {
            encodeTilesAv1(caps, bitmap, plan, quality)
        }?.takeIf { it.size == plan.tileCount && it.none(ByteArray::isEmpty) } ?: return null

        val encodedGain = if (gainMap != null) {
            encodeGainMapAv1(caps, gainMap, quality) ?: return null
        } else {
            null
        }
        val muxed = muxAvifStillSafe(tilePackets, plan, exifTiff, gainMap, encodedGain, motionXmp, motionMp4)
            ?.takeIf(::isAvifContainer) ?: return null

        Log.debug(
            "StillSave",
            "avifOsEncodeMs=${SystemClock.elapsedRealtime() - started} " +
                "codec=${caps.codecName} hw=${caps.isHardware} tiles=${plan.cols}x${plan.rows} " +
                "tile=${plan.tileWidth}x${plan.tileHeight} out=${width}x$height " +
                "gain=${encodedGain != null} bytes=${muxed.size}",
        )
        return muxed
    }

    private fun encodeGainMapAv1(
        caps: AvifEncoderCapabilities,
        gainMap: GainMapFrame,
        quality: Float,
    ): EncodedGainMap? {
        val (gainW, gainH) = AvifTileGrid.alignSingleFrame(gainMap.width, gainMap.height, caps.toLimits())
            ?: return null
        val grayAligned = AvifTileGrid.resizeGrayscale(
            gainMap.gray, gainMap.width, gainMap.height, gainW, gainH,
        )
        val bitstream = runCodecCatching("OS video/av01 gain-map encode failed") {
            encodeGrayscaleAv1(caps, grayAligned, gainW, gainH, quality)
        }?.takeIf { it.isNotEmpty() } ?: return null
        return EncodedGainMap(bitstream, gainW, gainH)
    }

    @Suppress("LongParameterList")
    private fun muxAvifStillSafe(
        tilePackets: List<ByteArray>,
        plan: AvifTilePlan,
        exifTiff: ByteArray,
        gainMap: GainMapFrame?,
        encodedGain: EncodedGainMap?,
        motionXmp: ByteArray?,
        motionMp4: ByteArray?,
    ): ByteArray? = try {
        val params = gainMap?.params
        StitchNative.muxAvifStill(
            tiles = tilePackets.toTypedArray(),
            gridCols = plan.cols,
            gridRows = plan.rows,
            tileWidth = plan.tileWidth,
            tileHeight = plan.tileHeight,
            outputWidth = plan.outputWidth,
            outputHeight = plan.outputHeight,
            fullRange = true,
            exif = exifTiff,
            gainBitstream = encodedGain?.bitstream,
            gainWidth = encodedGain?.width ?: 0,
            gainHeight = encodedGain?.height ?: 0,
            gainMin = params?.min ?: 0f,
            gainMax = params?.max ?: 0f,
            gainGamma = params?.gamma ?: 0f,
            offsetSdr = params?.offsetSdr ?: 0f,
            offsetHdr = params?.offsetHdr ?: 0f,
            hdrCapacityMin = params?.hdrCapacityMin ?: 0f,
            hdrCapacityMax = params?.hdrCapacityMax ?: 0f,
            motionXmp = motionXmp,
            motionMp4 = motionMp4,
        )
    } catch (e: UnsatisfiedLinkError) {
        Log.status("StillEncoder", "AVIF container mux unavailable", e)
        null
    }

    private fun muxExifSafe(raw: ByteArray, exifTiff: ByteArray): ByteArray? = try {
        StitchNative.muxAvifExif(raw, exifTiff)
    } catch (e: UnsatisfiedLinkError) {
        Log.status("StillEncoder", "AVIF EXIF mux unavailable", e)
        null
    }

    private fun muxMotionSafe(avif: ByteArray, xmp: ByteArray, mp4: ByteArray): ByteArray? = try {
        StitchNative.muxAvifMotionPhoto(avif, xmp, mp4)
    } catch (e: UnsatisfiedLinkError) {
        Log.status("StillEncoder", "AVIF motion mux unavailable", e)
        null
    }

    private inline fun <T> runCodecCatching(message: String, block: () -> T?): T? = try {
        block()
    } catch (e: MediaCodec.CodecException) {
        Log.status("StillEncoder", message, e)
        null
    } catch (e: IllegalStateException) {
        Log.status("StillEncoder", message, e)
        null
    } catch (e: IllegalArgumentException) {
        Log.status("StillEncoder", message, e)
        null
    } catch (e: IOException) {
        Log.status("StillEncoder", message, e)
        null
    }

    /** Encodes all [AvifTilePlan.tileCount] tiles in row-major order on one `video/av01` codec. */
    private fun encodeTilesAv1(
        caps: AvifEncoderCapabilities,
        bitmap: Bitmap,
        plan: AvifTilePlan,
        quality: Float,
    ): List<ByteArray>? {
        val tileW = plan.tileWidth
        val tileH = plan.tileHeight
        val tileArgb = IntArray(tileW * tileH)
        val converter = ArgbToI420Converter(tileW, tileH, fullRangeBt709 = true)
        return runAv1CodecSession(caps, tileW, tileH, plan.tileCount, quality) { tileIndex, image ->
            val row = tileIndex / plan.cols
            val col = tileIndex % plan.cols
            val bounds = AvifTileGrid.tileBounds(plan, col, row)
            bitmap.getPixels(tileArgb, 0, tileW, bounds.srcX, bounds.srcY, bounds.validWidth, bounds.validHeight)
            AvifTileGrid.clampTileEdgesInPlace(tileArgb, tileW, tileH, bounds.validWidth, bounds.validHeight)
            val planes = image.planes
            converter.convert(
                tileArgb,
                YuvPlane(planes[0].buffer, planes[0].rowStride, planes[0].pixelStride),
                YuvPlane(planes[1].buffer, planes[1].rowStride, planes[1].pixelStride),
                YuvPlane(planes[2].buffer, planes[2].rowStride, planes[2].pixelStride),
            )
        }
    }

    /** Encodes one grayscale gain-map frame (`Y = gray`, `U = 128`, `V = 128`) via `video/av01`. */
    private fun encodeGrayscaleAv1(
        caps: AvifEncoderCapabilities,
        gray: ByteArray,
        width: Int,
        height: Int,
        quality: Float,
    ): ByteArray? {
        val converter = ArgbToI420Converter(width, height, fullRangeBt709 = true)
        val frames = runAv1CodecSession(caps, width, height, frameCount = 1, quality = quality) { _, image ->
            val planes = image.planes
            converter.convertGrayscale(
                gray,
                YuvPlane(planes[0].buffer, planes[0].rowStride, planes[0].pixelStride),
                YuvPlane(planes[1].buffer, planes[1].rowStride, planes[1].pixelStride),
                YuvPlane(planes[2].buffer, planes[2].rowStride, planes[2].pixelStride),
            )
        }
        return frames?.singleOrNull()?.takeIf { it.isNotEmpty() }
    }

    private class Av1DrainState(val frameCount: Int) {
        val framesOut = ArrayList<ByteArray>(frameCount)
        val partial = ByteArrayOutputStream()
        var seqHeaderObu: ByteArray? = null
        var nextFeed = 0
        var eosQueued = false
        var outputEos = false
    }

    /**
     * Runs one all-intra `video/av01` [MediaCodec] session for [frameCount] frames,
     * interleaving input feeds and output drains to avoid buffer-pool deadlocks, and
     * guaranteeing every emitted keyframe OBU carries an `OBU_SEQUENCE_HEADER`.
     */
    private fun runAv1CodecSession(
        caps: AvifEncoderCapabilities,
        width: Int,
        height: Int,
        frameCount: Int,
        quality: Float,
        fillFrame: (frameIndex: Int, image: android.media.Image) -> Unit,
    ): List<ByteArray>? {
        var codec: MediaCodec? = null
        try {
            codec = MediaCodec.createByCodecName(caps.codecName)
            val format = buildVideoAv1Format(caps, width, height, quality)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val yuvSize = width * height * YUV420_NUMERATOR / YUV420_DENOMINATOR
            val info = MediaCodec.BufferInfo()
            val state = Av1DrainState(frameCount)
            val deadline = SystemClock.elapsedRealtime() + DEADLINE_MS

            while (!state.outputEos && SystemClock.elapsedRealtime() < deadline) {
                if (!stepAv1Feed(codec, yuvSize, state, fillFrame)) return null
                drainOneAv1Output(codec, info, state)
            }
            return if (state.outputEos && state.framesOut.size == frameCount) state.framesOut else null
        } finally {
            stopAndRelease(codec)
        }
    }

    private fun stepAv1Feed(
        codec: MediaCodec,
        yuvSize: Int,
        state: Av1DrainState,
        fillFrame: (Int, android.media.Image) -> Unit,
    ): Boolean {
        if (state.eosQueued) return true
        val inIdx = codec.dequeueInputBuffer(if (state.nextFeed == 0) TIMEOUT_US else 0L)
        if (inIdx < 0) return true
        if (state.nextFeed < state.frameCount) {
            val image = codec.getInputImage(inIdx) ?: return false
            fillFrame(state.nextFeed, image)
            codec.queueInputBuffer(inIdx, 0, yuvSize, state.nextFeed * FRAME_INTERVAL_US, 0)
            state.nextFeed++
        } else {
            codec.queueInputBuffer(
                inIdx, 0, 0, state.nextFeed * FRAME_INTERVAL_US, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            state.eosQueued = true
        }
        return true
    }

    private fun drainOneAv1Output(codec: MediaCodec, info: MediaCodec.BufferInfo, state: Av1DrainState) {
        val outIdx = codec.dequeueOutputBuffer(info, TIMEOUT_US)
        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val csd0 = codec.outputFormat.getByteBuffer("csd-0")
            if (csd0 != null && state.seqHeaderObu == null) {
                state.seqHeaderObu = extractSequenceHeaderObu(copyBuffer(csd0))
            }
            return
        }
        if (outIdx < 0) return

        val outBuf = codec.getOutputBuffer(outIdx)
        val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
        val isPartial = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            (info.flags and MediaCodec.BUFFER_FLAG_PARTIAL_FRAME) != 0
        if (outBuf != null && info.size > 0) {
            val chunk = copyBufferSlice(outBuf, info.offset, info.size)
            consumeAv1OutputChunk(chunk, isConfig, isPartial, state)
        }
        codec.releaseOutputBuffer(outIdx, false)
        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
            flushPartialAv1Packet(state)
            state.outputEos = true
        }
    }

    private fun consumeAv1OutputChunk(
        chunk: ByteArray,
        isConfig: Boolean,
        isPartial: Boolean,
        state: Av1DrainState,
    ) {
        if (isConfig) {
            state.seqHeaderObu = extractSequenceHeaderObu(chunk) ?: state.seqHeaderObu
            return
        }
        state.partial.write(chunk)
        if (!isPartial) {
            flushPartialAv1Packet(state)
        }
    }

    private fun flushPartialAv1Packet(state: Av1DrainState) {
        if (state.partial.size() == 0) return
        val packet = state.partial.toByteArray()
        state.partial.reset()
        if (state.seqHeaderObu == null) {
            state.seqHeaderObu = extractSequenceHeaderObu(packet)
        }
        state.framesOut.add(ensureSequenceHeaderObu(packet, state.seqHeaderObu))
    }

    private fun buildVideoAv1Format(
        caps: AvifEncoderCapabilities,
        width: Int,
        height: Int,
        quality: Float,
    ): MediaFormat = MediaFormat.createVideoFormat(AV1_VIDEO_MIME, width, height).apply {
        setInteger(
            MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
        )
        setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0)
        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_FULL)
        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        if (caps.supportsCq) {
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)
            setInteger(
                MediaFormat.KEY_QUALITY,
                quality.toInt().coerceIn(QUALITY_MIN, QUALITY_MAX).takeIf { it > 0 } ?: DEFAULT_CQ_QUALITY,
            )
        } else {
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            setInteger(MediaFormat.KEY_BIT_RATE, targetVbrBitrate(width, height, caps.maxBitrate))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setInteger(MediaFormat.KEY_VIDEO_QP_I_MIN, QP_I_MIN)
                setInteger(MediaFormat.KEY_VIDEO_QP_I_MAX, QP_I_MAX)
            }
        }
    }

    /** One-frame `image/avif` MediaCodec encode: feed full-range YUV 4:2:0, EOS, drain to EOS. */
    private fun runImageAvifCodec(
        codecName: String,
        bitmap: Bitmap,
        width: Int,
        height: Int,
        quality: Float,
    ): ByteArray? {
        var codec: MediaCodec? = null
        try {
            codec = MediaCodec.createByCodecName(codecName)
            codec.configure(buildImageAvifFormat(width, height, quality), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val deadline = SystemClock.elapsedRealtime() + DEADLINE_MS
            if (!feedSingleImageFrame(codec, bitmap, width, height, deadline)) return null
            return drainSingleImageOutput(codec, deadline)
        } finally {
            stopAndRelease(codec)
        }
    }

    private fun buildImageAvifFormat(width: Int, height: Int, quality: Float): MediaFormat =
        MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, AVIF_IMAGE_MIME)
            setInteger(MediaFormat.KEY_WIDTH, width)
            setInteger(MediaFormat.KEY_HEIGHT, height)
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_FULL)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            setInteger(MediaFormat.KEY_QUALITY, quality.toInt().coerceIn(QUALITY_MIN, QUALITY_MAX))
        }

    private fun feedSingleImageFrame(
        codec: MediaCodec,
        bitmap: Bitmap,
        width: Int,
        height: Int,
        deadline: Long,
    ): Boolean {
        while (SystemClock.elapsedRealtime() < deadline) {
            val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
            if (inIndex < 0) continue
            val image = codec.getInputImage(inIndex) ?: return false
            val argb = IntArray(width * height)
            bitmap.getPixels(argb, 0, width, 0, 0, width, height)
            val planes = image.planes
            ArgbToI420Converter(width, height, fullRangeBt709 = true).convert(
                argb,
                YuvPlane(planes[0].buffer, planes[0].rowStride, planes[0].pixelStride),
                YuvPlane(planes[1].buffer, planes[1].rowStride, planes[1].pixelStride),
                YuvPlane(planes[2].buffer, planes[2].rowStride, planes[2].pixelStride),
            )
            val size = width * height * YUV420_NUMERATOR / YUV420_DENOMINATOR
            codec.queueInputBuffer(inIndex, 0, size, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return true
        }
        return false
    }

    private fun drainSingleImageOutput(codec: MediaCodec, deadline: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        while (SystemClock.elapsedRealtime() < deadline) {
            val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            if (outIndex >= 0) {
                val buffer = codec.getOutputBuffer(outIndex)
                if (buffer != null && info.size > 0 &&
                    (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                ) {
                    out.write(copyBufferSlice(buffer, info.offset, info.size))
                }
                codec.releaseOutputBuffer(outIndex, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    return out.toByteArray().takeIf { it.isNotEmpty() }
                }
            }
        }
        return null
    }

    /** Computes the high-quality VBR target bitrate clamped to the codec's ceiling. */
    internal fun targetVbrBitrate(tileWidth: Int, tileHeight: Int, maxBitrate: Int): Int {
        val tilePixels = tileWidth.toLong() * tileHeight.toLong()
        val desired = maxOf(VBR_MIN_BITRATE, tilePixels * VBR_BITS_PER_PIXEL)
        return minOf(maxBitrate.toLong().coerceAtLeast(1L), desired).toInt()
    }

    /** True when [bytes] begins with an AV1 `OBU_SEQUENCE_HEADER` (`(b0 >> 3) & 0x0F == 1`). */
    internal fun startsWithSequenceHeaderObu(bytes: ByteArray): Boolean = isLeadingSeqHeader(bytes)

    /**
     * Extracts the raw `OBU_SEQUENCE_HEADER` bytes from either a raw OBU stream
     * or an ISOBMFF `av1C` codec-config payload (`0x81 ... [configOBUs]`).
     */
    internal fun extractSequenceHeaderObu(bytes: ByteArray): ByteArray? = extractSeqHeaderFromBytes(bytes)

    /**
     * Ensures [frameObu] carries an `OBU_SEQUENCE_HEADER` so it can be decoded
     * independently as an AVIF item. If missing and [seqHeaderObu] is known,
     * inserts [seqHeaderObu] after any leading `OBU_TEMPORAL_DELIMITER` (or at
     * byte 0 otherwise).
     */
    internal fun ensureSequenceHeaderObu(frameObu: ByteArray, seqHeaderObu: ByteArray?): ByteArray =
        prependSeqHeaderIfMissing(frameObu, seqHeaderObu)
}

private const val OBU_FORBIDDEN_MASK = 0x80
private const val OBU_TYPE_SHIFT = 3
private const val OBU_TYPE_MASK = 0x0F
private const val OBU_EXTENSION_MASK = 0x04
private const val OBU_SIZE_FIELD_MASK = 0x02
private const val OBU_TYPE_SEQUENCE_HEADER = 1
private const val OBU_TYPE_TEMPORAL_DELIMITER = 2
private const val AV1C_MARKER_VERSION = 0x81
private const val AV1C_HEADER_BYTES = 4
private const val LEB128_CONT_BIT = 0x80
private const val LEB128_VALUE_MASK = 0x7F
private const val LEB128_MAX_BYTES = 8
private const val LEB128_SHIFT_STEP = 7
private const val AVIF_HEADER_MIN_BYTES = 12
private const val FTYP_OFFSET = 4
private const val FTYP_LEN = 8

private fun stopAndRelease(codec: MediaCodec?) {
    if (codec == null) return
    try {
        codec.stop()
    } catch (e: IllegalStateException) {
        Log.dev("StillEncoder", "AVIF codec.stop failed", e)
    }
    try {
        codec.release()
    } catch (e: IllegalStateException) {
        Log.dev("StillEncoder", "AVIF codec.release failed", e)
    }
}

private fun copyBuffer(buffer: ByteBuffer): ByteArray {
    val dup = buffer.duplicate()
    val out = ByteArray(dup.remaining())
    dup.get(out)
    return out
}

private fun copyBufferSlice(buffer: ByteBuffer, offset: Int, size: Int): ByteArray {
    val dup = buffer.duplicate()
    dup.position(offset)
    dup.limit(offset + size)
    val out = ByteArray(size)
    dup.get(out)
    return out
}

private fun isAvifContainer(bytes: ByteArray): Boolean =
    bytes.size >= AVIF_HEADER_MIN_BYTES &&
        String(bytes, FTYP_OFFSET, FTYP_LEN, Charsets.US_ASCII) == "ftypavif"

private fun isLeadingSeqHeader(bytes: ByteArray): Boolean {
    if (bytes.isEmpty()) return false
    val b0 = bytes[0].toInt() and 0xFF
    val obuType = (b0 shr OBU_TYPE_SHIFT) and OBU_TYPE_MASK
    return (b0 and OBU_FORBIDDEN_MASK) == 0 && obuType == OBU_TYPE_SEQUENCE_HEADER
}

private fun extractSeqHeaderFromBytes(bytes: ByteArray): ByteArray? {
    if (bytes.isEmpty()) return null
    val isAv1c = bytes.size > AV1C_HEADER_BYTES && (bytes[0].toInt() and 0xFF) == AV1C_MARKER_VERSION
    return findSequenceHeaderObu(bytes, if (isAv1c) AV1C_HEADER_BYTES else 0)
}

private fun prependSeqHeaderIfMissing(frameObu: ByteArray, seqHeaderObu: ByteArray?): ByteArray {
    if (frameObu.isEmpty() || seqHeaderObu == null || seqHeaderObu.isEmpty()) return frameObu
    if (isLeadingSeqHeader(frameObu) || findSequenceHeaderObu(frameObu, 0) != null) {
        return frameObu
    }
    val insertPos = leadingTemporalDelimiterEnd(frameObu)
    val out = ByteArray(frameObu.size + seqHeaderObu.size)
    if (insertPos > 0) {
        System.arraycopy(frameObu, 0, out, 0, insertPos)
    }
    System.arraycopy(seqHeaderObu, 0, out, insertPos, seqHeaderObu.size)
    System.arraycopy(frameObu, insertPos, out, insertPos + seqHeaderObu.size, frameObu.size - insertPos)
    return out
}

private fun findSequenceHeaderObu(bytes: ByteArray, initialPos: Int): ByteArray? {
    var pos = initialPos
    while (pos < bytes.size) {
        val obuStart = pos
        val header = bytes[pos++].toInt() and 0xFF
        if ((header and OBU_FORBIDDEN_MASK) != 0) return null
        val obuType = (header shr OBU_TYPE_SHIFT) and OBU_TYPE_MASK
        if ((header and OBU_EXTENSION_MASK) != 0) {
            pos++
            if (pos > bytes.size) return null
        }
        val payloadLen = if ((header and OBU_SIZE_FIELD_MASK) != 0) {
            val decoded = readLeb128(bytes, pos) ?: return null
            pos = decoded.second
            decoded.first
        } else {
            bytes.size - pos
        }
        val end = pos + payloadLen
        if (payloadLen < 0 || end > bytes.size) return null
        if (obuType == OBU_TYPE_SEQUENCE_HEADER) {
            return bytes.copyOfRange(obuStart, end)
        }
        pos = end
    }
    return null
}

private fun leadingTemporalDelimiterEnd(bytes: ByteArray): Int {
    if (bytes.isEmpty()) return 0
    val header = bytes[0].toInt() and 0xFF
    val obuType = (header shr OBU_TYPE_SHIFT) and OBU_TYPE_MASK
    if ((header and OBU_FORBIDDEN_MASK) != 0 || obuType != OBU_TYPE_TEMPORAL_DELIMITER) return 0
    var pos = 1
    if ((header and OBU_EXTENSION_MASK) != 0) {
        pos++
        if (pos > bytes.size) return 0
    }
    return if ((header and OBU_SIZE_FIELD_MASK) != 0) {
        val decoded = readLeb128(bytes, pos) ?: return 0
        val end = decoded.second + decoded.first
        if (end <= bytes.size) end else 0
    } else {
        0
    }
}

private fun readLeb128(bytes: ByteArray, start: Int): Pair<Int, Int>? {
    var value = 0L
    var pos = start
    for (i in 0 until LEB128_MAX_BYTES) {
        if (pos >= bytes.size) return null
        val b = bytes[pos++].toInt() and 0xFF
        value = value or ((b and LEB128_VALUE_MASK).toLong() shl (i * LEB128_SHIFT_STEP))
        if ((b and LEB128_CONT_BIT) == 0) {
            return if (value <= Int.MAX_VALUE) value.toInt() to pos else null
        }
    }
    return null
}
