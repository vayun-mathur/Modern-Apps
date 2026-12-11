package com.vayunmathur.files.platform

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

private const val TAG_AV1 = "VideoAv1"
private const val AV1_MIME = MediaFormat.MIMETYPE_VIDEO_AV1
private const val TIMEOUT_US = 10_000L
private const val MIN_VIDEO_BITRATE = 300_000
private const val MAX_VIDEO_BITRATE = 10_000_000
private const val DEFAULT_FRAME_RATE = 30
private const val KEYFRAME_INTERVAL_SECONDS = 2
private const val BITRATE_SCALE_PERCENT = 55L
private const val AUDIO_BUFFER_BYTES = 1024 * 1024
private const val FINAL_DRAIN_ATTEMPTS = 200
private const val MICROS_PER_MILLI = 1000f

/**
 * Transcodes one video file to AV1 in an MP4 container using only platform
 * codecs. AAC audio is passed through compressed; other audio is dropped
 * rather than failing the video. Returns false when no AV1 encoder exists
 * or the source is already AV1.
 */
internal object VideoAv1Transcoder {
    fun hasAv1Encoder(): Boolean =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(AV1_MIME, ignoreCase = true) }
        }

    fun isAlreadyAv1(file: File): Boolean {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            (0 until extractor.trackCount).any { index ->
                extractor
                    .getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.equals(AV1_MIME, ignoreCase = true) == true
            }
        } catch (e: IOException) {
            Log.debug(TAG_AV1, "codec probe failed for ${file.name}", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_AV1, "codec probe rejected for ${file.name}", e)
            false
        } catch (e: SecurityException) {
            Log.debug(TAG_AV1, "codec probe denied for ${file.name}", e)
            false
        } finally {
            extractor.release()
        }
    }

    suspend fun transcode(
        source: File,
        dest: File,
        onProgress: (Float) -> Unit,
    ): File? {
        if (!hasAv1Encoder() || isAlreadyAv1(source)) return null
        if (!AudioOpusTranscoder.hasAudioTrack(source)) {
            return if (TranscodeRun(source, dest, onProgress).execute()) dest else null
        }
        return transcodeWithOpusAudio(source, dest, onProgress)
    }

    private suspend fun transcodeWithOpusAudio(
        source: File,
        dest: File,
        onProgress: (Float) -> Unit,
    ): File? {
        val parent = dest.parentFile ?: return null
        val stamp = System.nanoTime()
        val videoTemp = File(parent, ".video-only-$stamp.mp4.tmp")
        val audioTemp = File(parent, ".audio-only-$stamp.mp4.tmp")
        try {
            if (!TranscodeRun(source, videoTemp, onProgress).execute()) return null
            if (!AudioOpusTranscoder.transcode(source, audioTemp, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)) {
                return null
            }
            if (remux(videoTemp, audioTemp, dest, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)) {
                return dest
            }
            // MP4 would not take the Opus track on this device: fall back to WebM,
            // which carries AV1 + Opus natively, rather than dropping the audio.
            val audioWebm = File(parent, ".audio-only-$stamp.webm.tmp")
            val destWebm = File(dest.absolutePath + ".webm")
            try {
                if (!AudioOpusTranscoder.transcode(source, audioWebm, MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM)) {
                    return null
                }
                return if (remux(videoTemp, audioWebm, destWebm, MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM)) {
                    destWebm
                } else {
                    null
                }
            } finally {
                runCatching { audioWebm.delete() }
                if (!destWebm.isFile || destWebm.length() == 0L) runCatching { destWebm.delete() }
            }
        } finally {
            runCatching { videoTemp.delete() }
            runCatching { audioTemp.delete() }
        }
    }

    internal fun findTrack(
        extractor: MediaExtractor,
        prefix: String,
    ): Int {
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith(prefix)) return index
        }
        return -1
    }

    internal fun durationOf(source: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_AV1, "metadata rejected for ${source.name}", e)
            0L
        } catch (e: SecurityException) {
            Log.debug(TAG_AV1, "metadata denied for ${source.name}", e)
            0L
        } finally {
            retriever.release()
        }
    }

    internal fun rotationOf(source: File): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_AV1, "rotation probe rejected", e)
            0
        } catch (e: SecurityException) {
            Log.debug(TAG_AV1, "rotation probe denied", e)
            0
        } finally {
            retriever.release()
        }
    }

    internal fun locationOf(source: File): Pair<Float, Float>? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source.absolutePath)
            val raw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
            parseLocation(raw)
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_AV1, "location probe rejected", e)
            null
        } catch (e: SecurityException) {
            Log.debug(TAG_AV1, "location probe denied", e)
            null
        } finally {
            retriever.release()
        }
    }

    private fun parseLocation(raw: String?): Pair<Float, Float>? {
        if (raw.isNullOrBlank()) return null
        // ISO 6709 form: "+lat+long/" (optionally with altitude appended).
        val cleaned = raw.trim().removeSuffix("/")
        val parts = cleaned.split("+", "-").filter { it.isNotBlank() }
        // Re-split keeping signs by scanning for sign boundaries.
        val coords = mutableListOf<Float>()
        var index = 0
        while (index < cleaned.length && coords.size < 2) {
            if (cleaned[index] == '+' || cleaned[index] == '-') {
                var end = index + 1
                while (end < cleaned.length && cleaned[end] != '+' && cleaned[end] != '-') end++
                cleaned.substring(index, end).toFloatOrNull()?.let { coords.add(it) }
                index = end
            } else {
                index++
            }
        }
        if (parts.isEmpty() || coords.size < 2) return null
        return coords[0] to coords[1]
    }

    /**
     * Remuxes a video-only AV1 file and an Opus-only file into one container.
     * Samples are copied compressed, per track, so no re-encode happens here.
     */
    internal fun remux(
        videoFile: File,
        audioFile: File,
        dest: File,
        outputFormat: Int,
    ): Boolean {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)
            val videoTrack = findTrack(videoExtractor, "video/")
            val audioTrack = findTrack(audioExtractor, "audio/")
            if (videoTrack < 0 || audioTrack < 0) return false
            muxer = MediaMuxer(dest.absolutePath, outputFormat)
            val muxVideo = muxer.addTrack(videoExtractor.getTrackFormat(videoTrack))
            val muxAudio = muxer.addTrack(audioExtractor.getTrackFormat(audioTrack))
            muxer.start()
            videoExtractor.selectTrack(videoTrack)
            copySamples(videoExtractor, muxer, muxVideo)
            audioExtractor.selectTrack(audioTrack)
            copySamples(audioExtractor, muxer, muxAudio)
            muxer.stop()
            dest.length() > 0L
        } catch (e: IOException) {
            Log.status(TAG_AV1, "remux failed for ${dest.name}", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_AV1, "remux rejected for ${dest.name}", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG_AV1, "remux state error for ${dest.name}", e)
            false
        } finally {
            runCatching { muxer?.release() }
            videoExtractor.release()
            audioExtractor.release()
        }
    }

    private fun copySamples(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        track: Int,
    ) {
        val buffer = java.nio.ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            info.offset = 0
            info.size = size
            info.presentationTimeUs = extractor.sampleTime
            info.flags = extractor.sampleFlags
            buffer.position(0)
            buffer.limit(size)
            muxer.writeSampleData(track, buffer, info)
            extractor.advance()
        }
    }

    internal fun targetBitrate(
        sourceBitrate: Int,
        source: File,
        durationMs: Long,
        width: Int,
        height: Int,
        frameRate: Int,
    ): Int {
        val fromSource =
            when {
                sourceBitrate > 0 -> (sourceBitrate * BITRATE_SCALE_PERCENT / 100L).toInt()
                durationMs > 0L -> ((source.length() * 8L * 1000L / durationMs) * BITRATE_SCALE_PERCENT / 100L).toInt()
                else -> (width.toLong() * height.toLong() * frameRate.toLong() / 10L).toInt()
            }
        return fromSource.coerceIn(MIN_VIDEO_BITRATE, MAX_VIDEO_BITRATE)
    }
}

/** One AV1 transcode: probed formats, codecs and muxer, released together. */
private class TranscodeRun(
    private val source: File,
    private val dest: File,
    private val onProgress: (Float) -> Unit,
) {
    private var extractor: MediaExtractor? = null
    private var muxer: MediaMuxer? = null
    private var decoder: MediaCodec? = null
    private var encoder: MediaCodec? = null
    private var muxerStarted = false
    private var muxerVideoTrack = -1
    private var durationMs = 0L

    suspend fun execute(): Boolean =
        try {
            val started = setup()
            if (!started) {
                false
            } else {
                pumpAndFinish()
                dest.length() > 0L
            }
        } catch (e: IOException) {
            Log.status(TAG_AV1, "AV1 transcode failed for ${source.name}", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_AV1, "AV1 transcode rejected for ${source.name}", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG_AV1, "AV1 transcode state error for ${source.name}", e)
            false
        } catch (e: SecurityException) {
            Log.status(TAG_AV1, "AV1 transcode denied for ${source.name}", e)
            false
        } finally {
            releaseAll()
        }

    private fun setup(): Boolean {
        durationMs = VideoAv1Transcoder.durationOf(source)
        val ext = MediaExtractor()
        extractor = ext
        ext.setDataSource(source.absolutePath)
        val videoTrack = VideoAv1Transcoder.findTrack(ext, "video/")
        if (videoTrack < 0) return false
        val inputFormat = ext.getTrackFormat(videoTrack)
        val inputMime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return false
        // Audio is handled by the Opus two-pass path in VideoAv1Transcoder; this run is video-only.
        val createdMuxer = MediaMuxer(dest.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = createdMuxer
        val rotation = VideoAv1Transcoder.rotationOf(source)
        if (rotation != 0) createdMuxer.setOrientationHint(rotation)
        val location = VideoAv1Transcoder.locationOf(source)
        if (location != null) createdMuxer.setLocation(location.first, location.second)
        encoder = createEncoder(inputFormat)
        val createdDecoder = MediaCodec.createDecoderByType(inputMime)
        decoder = createdDecoder
        createdDecoder.configure(inputFormat, null, null, 0)
        ext.selectTrack(videoTrack)
        createdDecoder.start()
        encoder?.start()
        return true
    }

    private fun createEncoder(inputFormat: MediaFormat): MediaCodec {
        val width = inputFormat.getInteger(MediaFormat.KEY_WIDTH)
        val height = inputFormat.getInteger(MediaFormat.KEY_HEIGHT)
        val frameRate =
            if (inputFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_FRAME_RATE)
            } else {
                DEFAULT_FRAME_RATE
            }
        val sourceBitrate =
            if (inputFormat.containsKey(MediaFormat.KEY_BIT_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_BIT_RATE)
            } else {
                0
            }
        val target =
            VideoAv1Transcoder.targetBitrate(sourceBitrate, source, durationMs, width, height, frameRate)
        val encoderFormat =
            MediaFormat.createVideoFormat(AV1_MIME, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, target)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEYFRAME_INTERVAL_SECONDS)
            }
        val created = MediaCodec.createEncoderByType(AV1_MIME)
        created.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        return created
    }

    private suspend fun pumpAndFinish() {
        val ext = extractor ?: return
        val dec = decoder ?: return
        val enc = encoder ?: return
        val mux = muxer ?: return
        VideoPump(ext, dec, enc, mux, durationMs, onProgress, ::ensureMuxerStarted).run()
        if (!muxerStarted) return
        mux.stop()
    }

    private fun ensureMuxerStarted(format: MediaFormat): Int {
        if (!muxerStarted) {
            val mux = muxer ?: return -1
            muxerVideoTrack = mux.addTrack(format)
            mux.start()
            muxerStarted = true
        }
        return muxerVideoTrack
    }

    private fun releaseAll() {
        runCatching { decoder?.stop() }
        runCatching { decoder?.release() }
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        runCatching { muxer?.release() }
        extractor?.release()
    }
}

/** Decoder-to-encoder YUV pump for one [TranscodeRun]. */
private class VideoPump(
    private val extractor: MediaExtractor,
    private val decoder: MediaCodec,
    private val encoder: MediaCodec,
    private val muxer: MediaMuxer,
    private val durationMs: Long,
    private val onProgress: (Float) -> Unit,
    private val onEncoderFormat: (MediaFormat) -> Int,
) {
    private val bufferInfo = MediaCodec.BufferInfo()
    private var inputDone = false
    private var decoderDone = false

    suspend fun run() {
        while (!decoderDone) {
            currentCoroutineContext().ensureActive()
            feedInput()
            drainEncoder()
            processDecoderOutput()
            drainEncoder()
            if (decoderDone) finalDrain()
        }
    }

    private fun feedInput() {
        if (inputDone) return
        val inputIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
        if (inputIndex < 0) return
        val inputBuffer = decoder.getInputBuffer(inputIndex)
        val sampleSize = if (inputBuffer != null) extractor.readSampleData(inputBuffer, 0) else -1
        if (sampleSize < 0) {
            decoder.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
        } else {
            decoder.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
            extractor.advance()
        }
    }

    private fun processDecoderOutput() {
        val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
        if (outputIndex < 0) return
        val isEos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        val image = decoder.getOutputImage(outputIndex)
        if (image != null && bufferInfo.size > 0) {
            feedEncoder(image, bufferInfo.presentationTimeUs, isEos)
            if (durationMs > 0L) {
                onProgress((bufferInfo.presentationTimeUs / MICROS_PER_MILLI) / durationMs.toFloat())
            }
        } else if (isEos) {
            feedEncoderEnd()
        }
        decoder.releaseOutputBuffer(outputIndex, false)
        if (isEos) decoderDone = true
    }

    private fun feedEncoder(
        image: android.media.Image,
        ptsUs: Long,
        isEos: Boolean,
    ) {
        val inputIndex = encoder.dequeueInputBuffer(TIMEOUT_US)
        if (inputIndex < 0) {
            image.close()
            return
        }
        val inputImage = encoder.getInputImage(inputIndex)
        if (inputImage != null) {
            copyYuvImage(image, inputImage)
            encoder.queueInputBuffer(
                inputIndex,
                0,
                yuvSize(inputImage),
                ptsUs,
                if (isEos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
            )
        } else {
            encoder.queueInputBuffer(
                inputIndex,
                0,
                0,
                ptsUs,
                if (isEos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
            )
        }
        image.close()
    }

    private fun feedEncoderEnd() {
        val inputIndex = encoder.dequeueInputBuffer(TIMEOUT_US)
        if (inputIndex >= 0) {
            encoder.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    private fun finalDrain() {
        var attempts = 0
        while (attempts < FINAL_DRAIN_ATTEMPTS) {
            if (drainEncoder()) break
            attempts++
        }
    }

    /** Returns true once the encoder EOS sample has been written to the muxer. */
    private fun drainEncoder(): Boolean {
        var sawEos = false
        while (!sawEos) {
            val outputIndex = encoder.dequeueOutputBuffer(bufferInfo, 0L)
            when {
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> return sawEos
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> onEncoderFormat(encoder.outputFormat)
                outputIndex >= 0 -> sawEos = writeEncoderOutput(outputIndex)
                else -> return sawEos
            }
        }
        return sawEos
    }

    private fun writeEncoderOutput(outputIndex: Int): Boolean {
        val outputBuffer = encoder.getOutputBuffer(outputIndex)
        val isEos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        if (outputBuffer != null && bufferInfo.size > 0) {
            outputBuffer.position(bufferInfo.offset)
            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
            // The muxer's first track is the AV1 video track (added first).
            muxer.writeSampleData(0, outputBuffer, bufferInfo)
        }
        encoder.releaseOutputBuffer(outputIndex, false)
        return isEos
    }

    private fun yuvSize(image: android.media.Image): Int {
        var total = 0
        for (plane in image.planes) total += plane.buffer.remaining()
        return total
    }
}

private fun copyYuvImage(
    src: android.media.Image,
    dst: android.media.Image,
) {
    val width = minOf(src.width, dst.width)
    val height = minOf(src.height, dst.height)
    for (planeIndex in src.planes.indices) {
        if (planeIndex >= dst.planes.size) break
        copyYuvPlane(src.planes[planeIndex], dst.planes[planeIndex], width, height, planeIndex > 0)
    }
}

private fun copyYuvPlane(
    srcPlane: android.media.Image.Plane,
    dstPlane: android.media.Image.Plane,
    width: Int,
    height: Int,
    isChroma: Boolean,
) {
    val srcBuffer = srcPlane.buffer.duplicate()
    val dstBuffer = dstPlane.buffer.duplicate()
    dstBuffer.clear()
    val rows = if (isChroma) height / 2 else height
    val cols = if (isChroma) width / 2 else width
    val rowBytes = ByteArray(cols * srcPlane.pixelStride)
    for (row in 0 until rows) {
        copyYuvRow(srcPlane, dstPlane, srcBuffer, dstBuffer, rowBytes, row)
    }
}

private fun copyYuvRow(
    srcPlane: android.media.Image.Plane,
    dstPlane: android.media.Image.Plane,
    srcBuffer: ByteBuffer,
    dstBuffer: ByteBuffer,
    rowBytes: ByteArray,
    row: Int,
) {
    val srcPos = row * srcPlane.rowStride
    if (srcPos >= srcBuffer.limit()) return
    srcBuffer.position(srcPos)
    val toRead = minOf(rowBytes.size, srcBuffer.remaining())
    srcBuffer.get(rowBytes, 0, toRead)
    val dstPos = row * dstPlane.rowStride
    if (dstPos >= dstBuffer.limit()) return
    dstBuffer.position(dstPos)
    if (dstPlane.pixelStride == srcPlane.pixelStride) {
        dstBuffer.put(rowBytes, 0, minOf(toRead, dstBuffer.remaining()))
        return
    }
    writeStridedRow(dstPlane, dstBuffer, rowBytes, toRead, srcPlane.pixelStride)
}

private fun writeStridedRow(
    dstPlane: android.media.Image.Plane,
    dstBuffer: ByteBuffer,
    rowBytes: ByteArray,
    toRead: Int,
    srcPixelStride: Int,
) {
    var offset = 0
    while (offset < toRead && dstBuffer.hasRemaining()) {
        dstBuffer.put(rowBytes[offset])
        var pad = 1
        while (pad < dstPlane.pixelStride && dstBuffer.hasRemaining()) {
            dstBuffer.put(0.toByte())
            pad++
        }
        offset += srcPixelStride
    }
}
