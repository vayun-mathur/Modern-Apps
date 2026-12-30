package com.vayunmathur.recorder.platform

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.IOException

/** Outcome of a finished recording take. */
data class RecordedTake(
    val file: File,
    val durationMs: Long,
)

/** Capture seam owned by [RecorderViewModel] so unit tests can substitute a deterministic recorder. */
internal interface RecordingCapture {
    val isRecording: Boolean

    fun start(file: File): Boolean

    fun readAmplitude(): Int

    fun stop(): RecordedTake?

    fun discard()
}

/**
 * The one owner of [MediaRecorder]: starts a take into a caller-supplied
 * file (MPEG-4 / AAC) and stops it, reporting the measured duration.
 * Elapsed timing stays with the caller (the ViewModel's ticker); this
 * class only owns the recorder resource and its thread-safe start/stop pairing.
 */
class AudioRecorder(
    private val context: Context,
) : RecordingCapture {
    /** Capture constants for the AAC take. */
    private companion object {
        const val TAG = "AudioRecorder"
        const val BIT_RATE = 128_000
        const val SAMPLE_RATE = 44_100
    }

    private val lock = Any()
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var startedAtElapsedMs: Long = 0L

    /** True while a take is running. */
    override val isRecording: Boolean
        get() = synchronized(lock) { recorder != null }

    /**
     * Reads the maximum microphone amplitude since the previous call (`0..32767`),
     * or `0` when not recording or if the underlying [MediaRecorder] rejects the read.
     */
    override fun readAmplitude(): Int =
        synchronized(lock) {
            val active = recorder ?: return 0
            try {
                active.maxAmplitude.coerceAtLeast(0)
            } catch (expected: IllegalStateException) {
                Log.debug(TAG, "MediaRecorder.maxAmplitude rejected", expected)
                0
            } catch (expected: RuntimeException) {
                Log.debug(TAG, "MediaRecorder.maxAmplitude failed", expected)
                0
            }
        }

    /**
     * Starts recording into [file]. Returns false (and releases any
     * half-built recorder and partial file) when the device refuses to start.
     */
    override fun start(file: File): Boolean =
        synchronized(lock) {
            stopQuietlyLocked()
            startedAtElapsedMs = SystemClock.elapsedRealtime()
            currentFile = file
            val created =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    MediaRecorder(context)
                } else {
                    @Suppress("DEPRECATION")
                    MediaRecorder()
                }
            try {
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
                Log.error(TAG, "Failed to start MediaRecorder", expected)
                cleanupFailedStartLocked(created, file)
                false
            } catch (expected: IOException) {
                Log.error(TAG, "I/O error starting MediaRecorder", expected)
                cleanupFailedStartLocked(created, file)
                false
            }
        }

    /**
     * Stops the running take. Returns the take with its measured duration,
     * or null when stopping failed (too-short take, already stopped); a
     * failed take's file is deleted by the caller via [discard].
     */
    override fun stop(): RecordedTake? =
        synchronized(lock) {
            val active = recorder ?: return null
            val file = currentFile ?: return null
            val durationMs = (SystemClock.elapsedRealtime() - startedAtElapsedMs).coerceAtLeast(0L)
            try {
                active.stop()
                RecordedTake(file, durationMs)
            } catch (expected: RuntimeException) {
                Log.status(TAG, "MediaRecorder.stop failed", expected)
                null
            } finally {
                releaseQuietly(active)
                recorder = null
                currentFile = null
            }
        }

    /** Stops any running take and deletes its partial file. */
    override fun discard() {
        synchronized(lock) {
            val file = currentFile
            stopQuietlyLocked()
            if (file != null && file.exists() && !file.delete()) {
                Log.status(TAG, "Failed to delete discarded recording file")
            }
        }
    }

    private fun cleanupFailedStartLocked(
        created: MediaRecorder,
        file: File,
    ) {
        releaseQuietly(created)
        recorder = null
        currentFile = null
        if (file.exists() && !file.delete()) {
            Log.debug(TAG, "Failed to delete partial file after start failure")
        }
    }

    private fun stopQuietlyLocked() {
        recorder?.let { active ->
            try {
                active.stop()
            } catch (expected: RuntimeException) {
                Log.debug(TAG, "MediaRecorder.stop failed during cleanup", expected)
            }
            releaseQuietly(active)
        }
        recorder = null
        currentFile = null
    }

    private fun releaseQuietly(active: MediaRecorder) {
        try {
            active.release()
        } catch (expected: RuntimeException) {
            Log.debug(TAG, "MediaRecorder.release failed", expected)
        }
    }
}
