package com.vayunmathur.recorder.platform

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.vayunmathur.library.log.Log
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.appendTranscript
import com.vayunmathur.recorder.domain.joinTranscriptSegments
import java.io.File
import java.io.IOException

/**
 * Transcribes a saved recording with the platform [SpeechRecognizer],
 * **on-device only**: when no on-device recognizer exists the caller is
 * told via [Callbacks.onUnavailable] and nothing is uploaded anywhere.
 *
 * The platform recognizer listens live (it has no file input), so the
 * recording is played back through the speaker while the recognizer
 * listens. Recognition is utterance-based, so each final result becomes
 * one segment and listening restarts while playback continues; partial
 * results stream to [Callbacks.onPreview] and a partial left behind by
 * an error is kept as a segment rather than dropped. Playback finishing
 * flushes the last utterance and completes the session.
 *
 * Must be created and used on the main thread (a [SpeechRecognizer]
 * requirement); audio preparation runs asynchronously via [MediaPlayer.prepareAsync]
 * and the recognizer service does its own work off-thread.
 */
class RecordingTranscriber(
    private val context: Context,
    private val callbacks: Callbacks,
) {
    /** Session events: previews stream, then exactly one terminal event. */
    interface Callbacks {
        /** Latest assembled text (final segments plus the live partial). */
        fun onPreview(text: String)

        /** Terminal: the full assembled transcript (possibly empty). */
        fun onFinished(text: String)

        /** Terminal: no on-device recognizer exists on this device. */
        fun onUnavailable()

        /** Terminal: transcription failed; [message] is user-readable. */
        fun onError(message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var player: MediaPlayer? = null
    private var segments: List<String> = emptyList()
    private var lastPartial: String = ""
    private var consecutiveErrors = 0
    private var playbackDone = false
    private var finished = false

    /** True when an on-device recognizer exists (the only kind this app will use). */
    fun isAvailable(): Boolean =
        try {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } catch (expected: RuntimeException) {
            Log.error(TAG, "Failed checking on-device speech recognition availability", expected)
            false
        }

    /**
     * Starts transcribing [file] from the beginning. Reports
     * [Callbacks.onUnavailable] instead of starting when no on-device
     * recognizer exists — a cloud-backed recognizer is never used.
     */
    fun start(file: File) {
        destroy()
        finished = false
        playbackDone = false
        consecutiveErrors = 0
        segments = emptyList()
        lastPartial = ""
        if (!isAvailable()) {
            finished = true
            callbacks.onUnavailable()
            return
        }
        val created =
            try {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } catch (expected: SecurityException) {
                Log.error(TAG, "Security denial creating on-device SpeechRecognizer", expected)
                failWith(context.getString(R.string.microphone_permission_needed))
                return
            } catch (expected: RuntimeException) {
                Log.error(TAG, "Failed creating on-device SpeechRecognizer", expected)
                failWith(context.getString(R.string.speech_recognition_error))
                return
            }
        recognizer = created
        created.setRecognitionListener(listener)
        prepareAudioAsync(file)
    }

    /** Stops the session without a terminal callback (the owner is leaving). */
    fun destroy() {
        finished = true
        mainHandler.removeCallbacksAndMessages(null)
        releaseResources()
    }

    private fun prepareAudioAsync(file: File) {
        val mediaPlayer = MediaPlayer()
        try {
            mediaPlayer.setDataSource(file.absolutePath)
            mediaPlayer.setOnPreparedListener { readyPlayer ->
                if (finished) {
                    releasePlayerQuietly(readyPlayer)
                    return@setOnPreparedListener
                }
                try {
                    readyPlayer.start()
                    startListening()
                } catch (expected: IllegalStateException) {
                    Log.error(TAG, "MediaPlayer.start failed during transcription", expected)
                    failWith(context.getString(R.string.playback_failed))
                }
            }
            mediaPlayer.setOnCompletionListener {
                if (finished) return@setOnCompletionListener
                playbackDone = true
                try {
                    recognizer?.stopListening()
                } catch (expected: RuntimeException) {
                    Log.debug(TAG, "SpeechRecognizer.stopListening failed on completion", expected)
                }
                // Flush fallback: finish with what we have if no terminal event follows.
                mainHandler.postDelayed({ finish() }, FLUSH_TIMEOUT_MS)
            }
            mediaPlayer.setOnErrorListener { _, what, extra ->
                Log.error(TAG, "Transcriber MediaPlayer error what=$what extra=$extra")
                failWith(context.getString(R.string.playback_failed))
                true
            }
            player = mediaPlayer
            mediaPlayer.prepareAsync()
        } catch (expected: IOException) {
            Log.error(TAG, "I/O error preparing audio for transcription", expected)
            releasePlayerQuietly(mediaPlayer)
            failWith(context.getString(R.string.playback_failed))
        } catch (expected: RuntimeException) {
            Log.error(TAG, "Runtime error preparing audio for transcription", expected)
            releasePlayerQuietly(mediaPlayer)
            failWith(context.getString(R.string.playback_failed))
        }
    }

    private fun startListening() {
        if (finished) return
        val intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        try {
            recognizer?.startListening(intent)
        } catch (expected: SecurityException) {
            Log.error(TAG, "SpeechRecognizer.startListening denied", expected)
            failWith(context.getString(R.string.microphone_permission_needed))
        } catch (expected: RuntimeException) {
            Log.error(TAG, "SpeechRecognizer.startListening failed", expected)
            failWith(context.getString(R.string.speech_recognition_error))
        }
    }

    private fun restartListeningSoon() {
        if (finished || playbackDone) return
        mainHandler.postDelayed({ startListening() }, RESTART_DELAY_MS)
    }

    private fun finish() {
        if (finished) return
        finished = true
        mainHandler.removeCallbacksAndMessages(null)
        val text = joinTranscriptSegments(segments + listOf(lastPartial))
        releaseResources()
        callbacks.onFinished(text)
    }

    private fun releaseResources() {
        player?.let(::releasePlayerQuietly)
        player = null
        recognizer?.let { active ->
            try {
                active.cancel()
            } catch (expected: RuntimeException) {
                Log.debug(TAG, "SpeechRecognizer.cancel failed during cleanup", expected)
            }
            try {
                active.destroy()
            } catch (expected: RuntimeException) {
                Log.debug(TAG, "SpeechRecognizer.destroy failed during cleanup", expected)
            }
        }
        recognizer = null
    }

    private fun releasePlayerQuietly(active: MediaPlayer) {
        try {
            if (active.isPlaying) active.stop()
        } catch (expected: IllegalStateException) {
            Log.debug(TAG, "Transcriber MediaPlayer.stop failed during cleanup", expected)
        }
        try {
            active.release()
        } catch (expected: RuntimeException) {
            Log.debug(TAG, "Transcriber MediaPlayer.release failed during cleanup", expected)
        }
    }

    private fun previewText(): String = appendTranscript(joinTranscriptSegments(segments), lastPartial)

    private fun handleRecognizerError(error: Int) {
        when {
            playbackDone -> finish()
            error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                Log.status(TAG, "SpeechRecognizer insufficient permissions")
                failWith(context.getString(R.string.microphone_permission_needed))
            }
            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                Log.status(TAG, "SpeechRecognizer busy")
                failWith(context.getString(R.string.recognizer_busy))
            }
            error in TERMINAL_ERRORS -> {
                Log.status(TAG, "SpeechRecognizer terminal error code=$error")
                failWith(context.getString(R.string.speech_recognition_error))
            }
            error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                restartListeningSoon()
            else -> {
                consecutiveErrors += 1
                Log.status(TAG, "SpeechRecognizer transient error code=$error count=$consecutiveErrors")
                if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                    failWith(context.getString(R.string.speech_recognition_error))
                } else {
                    restartListeningSoon()
                }
            }
        }
    }

    private val listener =
        object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) = Unit

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onEvent(
                eventType: Int,
                params: Bundle?,
            ) = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (finished) return
                firstResult(partialResults)?.let { partial ->
                    consecutiveErrors = 0
                    lastPartial = partial
                    callbacks.onPreview(previewText())
                }
            }

            override fun onResults(results: Bundle?) {
                if (finished) return
                consecutiveErrors = 0
                firstResult(results)?.let { finalText ->
                    segments = segments + finalText
                }
                lastPartial = ""
                callbacks.onPreview(joinTranscriptSegments(segments))
                if (playbackDone) finish() else restartListeningSoon()
            }

            override fun onError(error: Int) {
                if (finished) return
                // Keep a partial the recognizer left behind instead of dropping it.
                if (lastPartial.isNotBlank()) {
                    segments = segments + lastPartial
                    lastPartial = ""
                    callbacks.onPreview(joinTranscriptSegments(segments))
                }
                handleRecognizerError(error)
            }
        }

    private fun failWith(message: String) {
        if (finished) return
        destroy()
        callbacks.onError(message)
    }

    private fun firstResult(bundle: Bundle?): String? =
        bundle
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }

    /** Timing and error-classification constants for session restarts and flush. */
    private companion object {
        const val TAG = "RecordingTranscriber"
        const val RESTART_DELAY_MS = 300L
        const val FLUSH_TIMEOUT_MS = 3_000L
        const val MAX_CONSECUTIVE_ERRORS = 5
        val TERMINAL_ERRORS =
            setOf(
                SpeechRecognizer.ERROR_AUDIO,
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
                SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
            )
    }
}
