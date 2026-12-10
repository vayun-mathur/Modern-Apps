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
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.appendTranscript
import com.vayunmathur.recorder.domain.joinTranscriptSegments
import java.io.File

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
 * requirement); the recognizer service does its own work off-thread.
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
    private var playbackDone = false
    private var finished = false

    /** True when an on-device recognizer exists (the only kind this app will use). */
    fun isAvailable(): Boolean = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    /**
     * Starts transcribing [file] from the beginning. Reports
     * [Callbacks.onUnavailable] instead of starting when no on-device
     * recognizer exists — a cloud-backed recognizer is never used.
     */
    fun start(file: File) {
        destroy()
        finished = false
        playbackDone = false
        segments = emptyList()
        lastPartial = ""
        if (!isAvailable()) {
            callbacks.onUnavailable()
            return
        }
        val created = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        recognizer = created
        created.setRecognitionListener(listener)
        val mediaPlayer =
            try {
                MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    setOnCompletionListener {
                        playbackDone = true
                        runCatching { recognizer?.stopListening() }
                        // Flush fallback: finish with what we have if no terminal event follows.
                        mainHandler.postDelayed({ finish() }, FLUSH_TIMEOUT_MS)
                    }
                    prepare()
                }
            } catch (expected: Exception) {
                callbacks.onError(context.getString(R.string.playback_failed))
                destroy()
                return
            }
        player = mediaPlayer
        mediaPlayer.start()
        startListening()
    }

    /** Stops the session without a terminal callback (the owner is leaving). */
    fun destroy() {
        finished = true
        mainHandler.removeCallbacksAndMessages(null)
        player?.let { active ->
            runCatching { if (active.isPlaying) active.stop() }
            runCatching { active.release() }
        }
        player = null
        recognizer?.let { active ->
            runCatching { active.cancel() }
            runCatching { active.destroy() }
        }
        recognizer = null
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
        } catch (expected: Exception) {
            callbacks.onError(context.getString(R.string.speech_recognition_error))
            destroy()
        }
    }

    private fun restartListeningSoon() {
        if (finished || playbackDone) return
        mainHandler.postDelayed({ startListening() }, RESTART_DELAY_MS)
    }

    private fun finish() {
        if (finished) return
        finished = true
        val text = joinTranscriptSegments(segments + listOf(lastPartial))
        val playerToRelease = player
        player = null
        runCatching { playerToRelease?.release() }
        recognizer?.let { active ->
            runCatching { active.cancel() }
            runCatching { active.destroy() }
        }
        recognizer = null
        callbacks.onFinished(text)
    }

    private fun previewText(): String = appendTranscript(joinTranscriptSegments(segments), lastPartial)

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
                    lastPartial = partial
                    callbacks.onPreview(previewText())
                }
            }

            override fun onResults(results: Bundle?) {
                if (finished) return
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
                when {
                    playbackDone -> finish()
                    error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        failWith(context.getString(R.string.microphone_permission_needed))
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                        failWith(context.getString(R.string.recognizer_busy))
                    else -> restartListeningSoon()
                }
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

    /** Timing constants for session restarts and the end-of-playback flush. */
    private companion object {
        const val RESTART_DELAY_MS = 300L
        const val FLUSH_TIMEOUT_MS = 3_000L
    }
}
