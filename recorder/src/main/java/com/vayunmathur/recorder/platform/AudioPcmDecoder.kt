package com.vayunmathur.recorder.platform

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.vayunmathur.library.log.Log
import com.vayunmathur.recorder.domain.Pcm16kMonoResampler
import com.vayunmathur.recorder.domain.PcmSampleFormat
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer

/** Decoded temporary 16 kHz mono 16-bit little-endian PCM file ready for `EXTRA_AUDIO_SOURCE`. */
internal data class DecodedPcmFile(
    val file: File,
    val sampleCount: Long,
)

/**
 * OS-provided [MediaExtractor] / [MediaCodec] decoder turning saved recordings (M4A/AAC, WAV/PCM,
 * OGG/Opus, etc.) into temporary 16 kHz mono 16-bit little-endian PCM files for `EXTRA_AUDIO_SOURCE`.
 */
internal object AudioPcmDecoder {
    /**
     * Decodes [sourceFile] into a temporary 16 kHz mono 16-bit LE PCM file under [cacheDir].
     * Returns null on error or cancellation, always deleting any partial output file.
     */
    fun decodeToPcm16k(
        sourceFile: File,
        cacheDir: File,
        isCancelled: () -> Boolean = { false },
    ): DecodedPcmFile? = decodeRecordingToPcm16k(sourceFile, cacheDir, isCancelled)
}

internal fun decodeRecordingToPcm16k(
    sourceFile: File,
    cacheDir: File,
    isCancelled: () -> Boolean = { false },
): DecodedPcmFile? {
    if (!sourceFile.isFile || sourceFile.length() <= 0L) return null
    val outputFile = createTempPcmFile(cacheDir) ?: return null
    val extractor = MediaExtractor()
    val decoded =
        try {
            decodeWithExtractor(extractor, sourceFile, outputFile, isCancelled)
        } catch (expected: IOException) {
            Log.error(DECODER_TAG, "I/O error decoding recording for transcription", expected)
            null
        } catch (expected: IllegalStateException) {
            Log.error(DECODER_TAG, "Codec state error decoding recording for transcription", expected)
            null
        } catch (expected: IllegalArgumentException) {
            Log.error(DECODER_TAG, "Invalid media format decoding recording for transcription", expected)
            null
        } catch (expected: MediaCodec.CodecException) {
            Log.error(DECODER_TAG, "MediaCodec error decoding recording for transcription", expected)
            null
        } finally {
            try {
                extractor.release()
            } catch (expected: RuntimeException) {
                Log.debug(DECODER_TAG, "MediaExtractor.release failed", expected)
            }
        }
    if (decoded == null) {
        deleteQuietly(outputFile)
    }
    return decoded
}

private fun createTempPcmFile(cacheDir: File): File? =
    try {
        File.createTempFile(PCM_TEMP_PREFIX, PCM_TEMP_SUFFIX, cacheDir)
    } catch (expected: IOException) {
        Log.error(DECODER_TAG, "Failed creating temp PCM file", expected)
        null
    }

private fun decodeWithExtractor(
    extractor: MediaExtractor,
    sourceFile: File,
    outputFile: File,
    isCancelled: () -> Boolean,
): DecodedPcmFile? {
    extractor.setDataSource(sourceFile.absolutePath)
    val trackIndex = findAudioTrackIndex(extractor)
    if (trackIndex < 0) {
        Log.error(DECODER_TAG, "No audio track found in ${sourceFile.name}")
        return null
    }
    extractor.selectTrack(trackIndex)
    val trackFormat = extractor.getTrackFormat(trackIndex)
    val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
    val resampler = createResampler(trackFormat)
    val totalSamples =
        BufferedOutputStream(FileOutputStream(outputFile), OUTPUT_BUFFER_BYTES).use { out ->
            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                decodeRawTrack(extractor, resampler, out, isCancelled)
            } else {
                decodeCodecTrack(extractor, trackFormat, mime, resampler, out, isCancelled)
            }
        }
    return if (isCancelled() || totalSamples < 0L) {
        null
    } else {
        DecodedPcmFile(file = outputFile, sampleCount = totalSamples)
    }
}

private fun findAudioTrackIndex(extractor: MediaExtractor): Int {
    for (index in 0 until extractor.trackCount) {
        val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
        if (mime != null && mime.startsWith("audio/")) return index
    }
    return -1
}

private fun createResampler(format: MediaFormat): Pcm16kMonoResampler {
    val sampleRate = readIntOrDefault(format, MediaFormat.KEY_SAMPLE_RATE, Pcm16kMonoResampler.TARGET_SAMPLE_RATE)
    val channelCount = readIntOrDefault(format, MediaFormat.KEY_CHANNEL_COUNT, 1)
    val pcmEncoding = readIntOrDefault(format, MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
    return Pcm16kMonoResampler(sampleRate, channelCount, toSampleFormat(pcmEncoding))
}

private fun updateResampler(
    resampler: Pcm16kMonoResampler,
    format: MediaFormat,
) {
    val sampleRate = readIntOrDefault(format, MediaFormat.KEY_SAMPLE_RATE, Pcm16kMonoResampler.TARGET_SAMPLE_RATE)
    val channelCount = readIntOrDefault(format, MediaFormat.KEY_CHANNEL_COUNT, 1)
    val pcmEncoding = readIntOrDefault(format, MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
    resampler.reset(sampleRate, channelCount, toSampleFormat(pcmEncoding))
}

private fun readIntOrDefault(
    format: MediaFormat,
    key: String,
    defaultValue: Int,
): Int = if (format.containsKey(key)) format.getInteger(key) else defaultValue

private fun toSampleFormat(androidEncoding: Int): PcmSampleFormat =
    when (androidEncoding) {
        AudioFormat.ENCODING_PCM_8BIT -> PcmSampleFormat.PCM_8BIT
        AudioFormat.ENCODING_PCM_FLOAT -> PcmSampleFormat.PCM_FLOAT
        else -> PcmSampleFormat.PCM_16BIT
    }

private fun decodeRawTrack(
    extractor: MediaExtractor,
    resampler: Pcm16kMonoResampler,
    output: OutputStream,
    isCancelled: () -> Boolean,
): Long {
    val buffer = ByteBuffer.allocate(RAW_READ_BUFFER_BYTES)
    val scratch = ByteArray(RAW_READ_BUFFER_BYTES)
    var totalSamples = 0L
    while (!isCancelled()) {
        buffer.clear()
        val read = extractor.readSampleData(buffer, 0)
        if (read < 0) break
        if (read > 0) {
            buffer.position(0)
            buffer.get(scratch, 0, read)
            totalSamples += resampler.process(scratch, read, output).toLong()
        }
        extractor.advance()
    }
    return if (isCancelled()) -1L else totalSamples
}

private fun decodeCodecTrack(
    extractor: MediaExtractor,
    trackFormat: MediaFormat,
    mime: String,
    resampler: Pcm16kMonoResampler,
    output: OutputStream,
    isCancelled: () -> Boolean,
): Long {
    val codec = MediaCodec.createDecoderByType(mime)
    try {
        codec.configure(trackFormat, null, null, 0)
        codec.start()
        return pumpCodecLoop(extractor, codec, resampler, output, isCancelled)
    } finally {
        releaseCodecQuietly(codec)
    }
}

private fun pumpCodecLoop(
    extractor: MediaExtractor,
    codec: MediaCodec,
    resampler: Pcm16kMonoResampler,
    output: OutputStream,
    isCancelled: () -> Boolean,
): Long {
    val info = MediaCodec.BufferInfo()
    var scratch = ByteArray(CODEC_SCRATCH_BYTES)
    var inputDone = false
    var outputDone = false
    var totalSamples = 0L
    var emptyDrainsAfterEos = 0

    while (!outputDone && !isCancelled()) {
        if (!inputDone) {
            inputDone = feedCodecInput(extractor, codec)
        }
        val outIndex = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
        when {
            outIndex >= 0 -> {
                emptyDrainsAfterEos = 0
                val outBuf = codec.getOutputBuffer(outIndex)
                if (outBuf != null && info.size > 0) {
                    if (scratch.size < info.size) scratch = ByteArray(info.size)
                    outBuf.position(info.offset)
                    outBuf.get(scratch, 0, info.size)
                    totalSamples += resampler.process(scratch, info.size, output).toLong()
                }
                codec.releaseOutputBuffer(outIndex, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    outputDone = true
                }
            }
            outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                updateResampler(resampler, codec.outputFormat)
            }
            outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                if (inputDone) {
                    emptyDrainsAfterEos += 1
                    if (emptyDrainsAfterEos >= MAX_EMPTY_DRAINS_AFTER_EOS) {
                        outputDone = true
                    }
                }
            }
        }
    }
    return if (isCancelled()) -1L else totalSamples
}

private fun feedCodecInput(
    extractor: MediaExtractor,
    codec: MediaCodec,
): Boolean {
    val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
    if (inIndex < 0) return false
    val inBuf = codec.getInputBuffer(inIndex) ?: return false
    val sampleSize = extractor.readSampleData(inBuf, 0)
    if (sampleSize < 0) {
        codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        return true
    }
    codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
    extractor.advance()
    return false
}

private fun releaseCodecQuietly(codec: MediaCodec) {
    try {
        codec.stop()
    } catch (expected: IllegalStateException) {
        Log.debug(DECODER_TAG, "MediaCodec.stop failed during cleanup", expected)
    }
    try {
        codec.release()
    } catch (expected: RuntimeException) {
        Log.debug(DECODER_TAG, "MediaCodec.release failed during cleanup", expected)
    }
}

private fun deleteQuietly(file: File) {
    if (file.exists() && !file.delete()) {
        Log.debug(DECODER_TAG, "Failed deleting temp PCM file ${file.name}")
    }
}

private const val DECODER_TAG = "AudioPcmDecoder"
private const val PCM_TEMP_PREFIX = "transcribe-"
private const val PCM_TEMP_SUFFIX = ".pcm"
private const val OUTPUT_BUFFER_BYTES = 16_384
private const val RAW_READ_BUFFER_BYTES = 16_384
private const val CODEC_SCRATCH_BYTES = 16_384
private const val CODEC_TIMEOUT_US = 10_000L
private const val MAX_EMPTY_DRAINS_AFTER_EOS = 500
