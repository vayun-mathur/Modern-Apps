package com.vayunmathur.recorder.platform

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/** Outcome of a finished recording take. */
data class RecordedTake(
    val file: File,
    val durationMs: Long,
)

/**
 * The one owner of [MediaRecorder]: starts a take into a caller-supplied
 * file (MPEG-4 / AAC) and stops it, reporting the measured duration.
 * Elapsed timing stays with the caller (the ViewModel's ticker); this
 * class only owns the recorder resource and its start/stop pairing.
 */
class AudioRecorder(
    private val context: Context,
) {
    /** Capture constants for the AAC take. */
    private companion object {
        const val BIT_RATE = 128_000
        const val SAMPLE_RATE = 44_100
    }

    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var startedAtElapsedMs: Long = 0L

    /** True while a take is running. */
    val isRecording: Boolean get() = recorder != null

    /**
     * Starts recording into [file]. Returns false (and releases any
     * half-built recorder) when the device refuses to start.
     */
    fun start(file: File): Boolean {
        stopQuietly()
        startedAtElapsedMs = android.os.SystemClock.elapsedRealtime()
        currentFile = file
        val created =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
        return try {
            created.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(BIT_RATE)
                setAudioSamplingRate(SAMPLE_RATE)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = created
            true
        } catch (expected: RuntimeException) {
            runCatching { created.release() }
            recorder = null
            currentFile = null
            false
        } catch (expected: java.io.IOException) {
            runCatching { created.release() }
            recorder = null
            currentFile = null
            false
        }
    }

    /**
     * Stops the running take. Returns the take with its measured duration,
     * or null when stopping failed (too-short take, already stopped); a
     * failed take's file is deleted by the caller via [discard].
     */
    fun stop(): RecordedTake? {
        val active = recorder ?: return null
        val file = currentFile ?: return null
        val durationMs = (android.os.SystemClock.elapsedRealtime() - startedAtElapsedMs).coerceAtLeast(0L)
        return try {
            active.stop()
            RecordedTake(file, durationMs)
        } catch (expected: RuntimeException) {
            null
        } finally {
            runCatching { active.release() }
            recorder = null
            currentFile = null
        }
    }

    /** Stops any running take and deletes its partial file. */
    fun discard() {
        val file = currentFile
        stopQuietly()
        file?.delete()
    }

    private fun stopQuietly() {
        recorder?.let { active ->
            runCatching { active.stop() }
            runCatching { active.release() }
        }
        recorder = null
        currentFile = null
    }
}
