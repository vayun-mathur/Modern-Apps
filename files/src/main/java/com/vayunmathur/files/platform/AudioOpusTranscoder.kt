package com.vayunmathur.files.platform

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

private const val TAG_OPUS = "AudioOpus"
private const val OPUS_MIME = MediaFormat.MIMETYPE_AUDIO_OPUS
private const val OPUS_TIMEOUT_US = 10_000L
private const val OPUS_MAX_STEREO_BITRATE = 128_000
private const val OPUS_MAX_MONO_BITRATE = 80_000
private const val OPUS_MIN_BITRATE = 24_000
private const val OPUS_MAX_INPUT_SIZE = 1024 * 1024
private const val OPUS_FINAL_DRAIN_ATTEMPTS = 200

/**
 * Decodes one audio track (a standalone audio file, or the audio track of a
 * video) and re-encodes it as Opus in the requested muxer container. Returns
 * false when there is no audio track, no Opus encoder, or the source audio
 * is already Opus.
 */
internal object AudioOpusTranscoder {
    fun hasOpusEncoder(): Boolean =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(OPUS_MIME, ignoreCase = true) }
        }

    fun hasAudioTrack(source: File): Boolean {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(source.absolutePath)
            VideoAv1Transcoder.findTrack(extractor, "audio/") >= 0
        } catch (e: IOException) {
            Log.debug(TAG_OPUS, "audio probe failed for ${source.name}", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_OPUS, "audio probe rejected for ${source.name}", e)
            false
        } catch (e: SecurityException) {
            Log.debug(TAG_OPUS, "audio probe denied for ${source.name}", e)
            false
        } finally {
            extractor.release()
        }
    }

    fun isAlreadyOpus(source: File): Boolean = audioMimeOf(source)?.equals(OPUS_MIME, ignoreCase = true) == true

    fun audioMimeOf(source: File): String? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(source.absolutePath)
            val track = VideoAv1Transcoder.findTrack(extractor, "audio/")
            if (track < 0) null else extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME)
        } catch (e: IOException) {
            Log.debug(TAG_OPUS, "mime probe failed for ${source.name}", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_OPUS, "mime probe rejected for ${source.name}", e)
            null
        } catch (e: SecurityException) {
            Log.debug(TAG_OPUS, "mime probe denied for ${source.name}", e)
            null
        } finally {
            extractor.release()
        }
    }

    suspend fun transcode(
        source: File,
        dest: File,
        outputFormat: Int = MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG,
    ): Boolean {
        if (!hasOpusEncoder() || isAlreadyOpus(source)) return false
        return AudioRun(source, dest, outputFormat).execute()
    }

    internal fun targetBitrate(
        sourceBitrate: Int,
        channelCount: Int,
    ): Int {
        val cap = if (channelCount > 1) OPUS_MAX_STEREO_BITRATE else OPUS_MAX_MONO_BITRATE
        val desired = if (sourceBitrate > 0) sourceBitrate else cap
        return desired.coerceIn(OPUS_MIN_BITRATE, cap)
    }
}

/** One audio decode-to-Opus run: extractor, decoder, encoder and muxer together. */
private class AudioRun(
    private val source: File,
    private val dest: File,
    private val outputFormat: Int,
) {
    private var extractor: MediaExtractor? = null
    private var decoder: MediaCodec? = null
    private var encoder: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var muxerTrack = -1
    private var muxerStarted = false

    suspend fun execute(): Boolean =
        try {
            if (!setup()) {
                false
            } else {
                pump()
                (muxerStarted && dest.length() > 0L)
            }
        } catch (e: IOException) {
            Log.status(TAG_OPUS, "Opus transcode failed for ${source.name}", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_OPUS, "Opus transcode rejected for ${source.name}", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG_OPUS, "Opus transcode state error for ${source.name}", e)
            false
        } catch (e: SecurityException) {
            Log.status(TAG_OPUS, "Opus transcode denied for ${source.name}", e)
            false
        } finally {
            releaseAll()
        }

    private fun setup(): Boolean {
        val ext = MediaExtractor()
        extractor = ext
        ext.setDataSource(source.absolutePath)
        val track = VideoAv1Transcoder.findTrack(ext, "audio/")
        if (track < 0) return false
        val inputFormat = ext.getTrackFormat(track)
        val inputMime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return false
        val sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val sourceBitrate =
            if (inputFormat.containsKey(MediaFormat.KEY_BIT_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_BIT_RATE)
            } else {
                0
            }
        val encoderFormat =
            MediaFormat.createAudioFormat(OPUS_MIME, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, AudioOpusTranscoder.targetBitrate(sourceBitrate, channels))
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, OPUS_MAX_INPUT_SIZE)
            }
        val createdEncoder = MediaCodec.createEncoderByType(OPUS_MIME)
        encoder = createdEncoder
        createdEncoder.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val createdDecoder = MediaCodec.createDecoderByType(inputMime)
        decoder = createdDecoder
        createdDecoder.configure(inputFormat, null, null, 0)
        muxer = MediaMuxer(dest.absolutePath, outputFormat)
        ext.selectTrack(track)
        createdDecoder.start()
        createdEncoder.start()
        return true
    }

    private suspend fun pump() {
        val bufferInfo = MediaCodec.BufferInfo()
        var inputDone = false
        var decoderDone = false
        while (!decoderDone) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) inputDone = feedDecoderInput()
            drainEncoder(bufferInfo)
            decoderDone = processDecoderOutput(bufferInfo)
            drainEncoder(bufferInfo)
        }
        finalDrain(bufferInfo)
        if (muxerStarted) muxer?.stop()
    }

    private fun feedDecoderInput(): Boolean {
        val dec = decoder ?: return true
        val ext = extractor ?: return true
        val inputIndex = dec.dequeueInputBuffer(OPUS_TIMEOUT_US)
        if (inputIndex < 0) return false
        val inputBuffer = dec.getInputBuffer(inputIndex)
        val sampleSize = if (inputBuffer != null) ext.readSampleData(inputBuffer, 0) else -1
        if (sampleSize < 0) {
            dec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return true
        }
        dec.queueInputBuffer(inputIndex, 0, sampleSize, ext.sampleTime, 0)
        ext.advance()
        return false
    }

    /** Returns true once the decoder has delivered its end-of-stream output. */
    private fun processDecoderOutput(bufferInfo: MediaCodec.BufferInfo): Boolean {
        val dec = decoder ?: return true
        val outputIndex = dec.dequeueOutputBuffer(bufferInfo, OPUS_TIMEOUT_US)
        if (outputIndex < 0) return false
        val isEos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        val outputBuffer = dec.getOutputBuffer(outputIndex)
        if (outputBuffer != null && bufferInfo.size > 0) {
            feedEncoder(outputBuffer, bufferInfo)
        } else if (isEos) {
            feedEncoderEnd()
        }
        dec.releaseOutputBuffer(outputIndex, false)
        return isEos
    }

    private fun feedEncoder(
        pcm: ByteBuffer,
        bufferInfo: MediaCodec.BufferInfo,
    ) {
        val enc = encoder ?: return
        val inputIndex = enc.dequeueInputBuffer(OPUS_TIMEOUT_US)
        if (inputIndex < 0) return
        val inputBuffer = enc.getInputBuffer(inputIndex) ?: return
        inputBuffer.clear()
        val toCopy = minOf(pcm.remaining(), inputBuffer.remaining())
        val duplicate = pcm.duplicate()
        duplicate.limit(duplicate.position() + toCopy)
        inputBuffer.put(duplicate)
        enc.queueInputBuffer(
            inputIndex,
            0,
            toCopy,
            bufferInfo.presentationTimeUs,
            bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM,
        )
    }

    private fun feedEncoderEnd() {
        val enc = encoder ?: return
        val inputIndex = enc.dequeueInputBuffer(OPUS_TIMEOUT_US)
        if (inputIndex >= 0) {
            enc.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    private fun finalDrain(bufferInfo: MediaCodec.BufferInfo) {
        var attempts = 0
        while (attempts < OPUS_FINAL_DRAIN_ATTEMPTS && muxerStarted) {
            if (drainEncoder(bufferInfo)) break
            attempts++
        }
        if (!muxerStarted) drainEncoder(bufferInfo)
    }

    /** Returns true once the encoder end-of-stream sample reaches the muxer. */
    private fun drainEncoder(bufferInfo: MediaCodec.BufferInfo): Boolean {
        val enc = encoder ?: return true
        val mux = muxer ?: return true
        var sawEos = false
        while (!sawEos) {
            val outputIndex = enc.dequeueOutputBuffer(bufferInfo, 0L)
            when {
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> return sawEos
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> startMuxer(enc.outputFormat)
                outputIndex >= 0 -> sawEos = writeSample(enc, mux, outputIndex, bufferInfo)
                else -> return sawEos
            }
        }
        return sawEos
    }

    private fun startMuxer(format: MediaFormat) {
        if (muxerStarted) return
        val mux = muxer ?: return
        muxerTrack = mux.addTrack(format)
        mux.start()
        muxerStarted = true
    }

    private fun writeSample(
        enc: MediaCodec,
        mux: MediaMuxer,
        outputIndex: Int,
        bufferInfo: MediaCodec.BufferInfo,
    ): Boolean {
        val outputBuffer = enc.getOutputBuffer(outputIndex)
        val isEos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        if (outputBuffer != null && bufferInfo.size > 0 && muxerStarted) {
            outputBuffer.position(bufferInfo.offset)
            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
            mux.writeSampleData(muxerTrack, outputBuffer, bufferInfo)
        }
        enc.releaseOutputBuffer(outputIndex, false)
        return isEos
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
