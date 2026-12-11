@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.openassistant.platform
import kotlin.uuid.Uuid
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Wav Recorder: a context implementation for wav recorder. */
class WavRecorder(val context: Context, val outputFile: File, val scope: CoroutineScope) {
    private var audioRecord: AudioRecord? = null
    @Volatile private var isRecording = false
    private var writer: Job? = null
    private val sampleRate = 16000
    private val channelConfig = AudioFormat.CHANNEL_IN_MONO
    private val audioFormat = AudioFormat.ENCODING_PCM_16BIT

    @SuppressLint("MissingPermission")
    fun start() {
        if (isRecording) return
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        check(minBuffer > 0) { "Unsupported AudioRecord configuration (minBuffer=$minBuffer)" }
        val record = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, channelConfig, audioFormat, minBuffer)
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("AudioRecord failed to initialize (state=${record.state})")
        }

        audioRecord = record
        isRecording = true
        try {
            record.startRecording()
        } catch (e: IllegalStateException) {
            isRecording = false
            audioRecord = null
            record.release()
            throw e
        }

        writer = scope.launch(Dispatchers.IO) {
            val tempRaw = File(context.cacheDir, "temp_${System.currentTimeMillis()}.raw")
            try {
                FileOutputStream(tempRaw).use { fos ->
                    val buffer = ByteArray(minBuffer)
                    while (isRecording) {
                        val read = record.read(buffer, 0, minBuffer)
                        if (read > 0) {
                            fos.write(buffer, 0, read)
                        } else if (read < 0) {
                            Log.status("WavRecorder", "AudioRecord.read returned error $read; stopping capture")
                            isRecording = false
                            break
                        }
                    }
                }
                writeWavFile(tempRaw, outputFile)
            } finally {
                tempRaw.delete()
                if (record.state == AudioRecord.STATE_INITIALIZED) {
                    try {
                        record.stop()
                    } catch (expected: IllegalStateException) {
                        Log.debug("WavRecorder", "AudioRecord already stopped during cleanup", expected)
                    }
                }
                record.release()
                if (audioRecord === record) audioRecord = null
            }
        }
    }

    fun stop() {
        isRecording = false
        val record = audioRecord ?: return
        if (record.state == AudioRecord.STATE_INITIALIZED) {
            try {
                record.stop()
            } catch (expected: IllegalStateException) {
                Log.debug("WavRecorder", "AudioRecord already stopped on stop()", expected)
            }
        }
        // When the IO writer is active, it owns record.release() in its finally block once
        // read() returns — releasing here concurrently with read() crashes native AudioRecord.
        if (writer == null) {
            record.release()
            audioRecord = null
        }
    }

    /**
     * Stop capturing, wait for the WAV to reach disk, and return it - null if none arrived.
     *
     * [stop] only ends the capture loop; the file is written by the coroutine [start] launched,
     * afterwards. A caller that reads [outputFile] as soon as [stop] returns finds nothing there,
     * which is silent rather than an error and reads exactly like audio not being supported.
     *
     * Stopping is folded in rather than left to the caller so the two cannot be ordered wrongly:
     * joining a writer whose loop is still running would wait forever. [stop] is idempotent, so
     * calling it first as well is harmless.
     *
     * The length test is against the header: [writeWavFile] always emits [WAV_HEADER_BYTES], so a
     * file of exactly that size captured no audio at all.
     */
    suspend fun finish(): File? {
        stop()
        writer?.join()
        writer = null
        return outputFile.takeIf { it.isFile && it.length() > WAV_HEADER_BYTES }
    }

    private fun writeWavFile(rawFile: File, wavFile: File) {
        val totalAudioLen = rawFile.length()
        val totalDataLen = totalAudioLen + RIFF_SIZE_OFFSET
        val byteRate = (BITS_PER_SAMPLE * sampleRate * CHANNELS / BITS_PER_BYTE).toLong()

        FileOutputStream(wavFile).use { out ->
            val header = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(totalDataLen.toInt())
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(SUBCHUNK1_SIZE)
            header.putShort(AUDIO_FORMAT_PCM)
            header.putShort(CHANNELS.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate.toInt())
            header.putShort(BLOCK_ALIGN)
            header.putShort(BITS_PER_SAMPLE.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(totalAudioLen.toInt())
            out.write(header.array())
            rawFile.inputStream().use { input ->
                input.copyTo(out, COPY_BUFFER_BYTES)
            }
        }
    }

    /** Shared constants and helpers for WavRecorder. */
    companion object {
        /** The canonical PCM WAV header this writes, and the size a silent file will be. */
        const val WAV_HEADER_BYTES = 44
        private const val COPY_BUFFER_BYTES = 8 * 1024
        private const val RIFF_SIZE_OFFSET = 36
        private const val BITS_PER_SAMPLE = 16
        private const val CHANNELS = 1
        private const val BITS_PER_BYTE = 8
        private const val SUBCHUNK1_SIZE = 16
        private const val AUDIO_FORMAT_PCM = 1.toShort()
        private const val BLOCK_ALIGN = 2.toShort()
    }
}

fun copyUriToFile(context: Context, uri: Uri): File? {
    val tempFile = File(context.cacheDir, "img_${System.currentTimeMillis()}_${Uuid.random()}.jpg")
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output)
            }
            if (tempFile.exists() && tempFile.length() > 0) {
                tempFile
            } else {
                tempFile.delete()
                Log.error("AudioRecorder", "Copy failed: File is empty or does not exist for $uri")
                null
            }
        }
    } catch (expected: Exception) {
        Log.error("AudioRecorder", "Error copying URI to file: $uri", expected)
        if (tempFile.exists()) tempFile.delete()
        null
    }
}
