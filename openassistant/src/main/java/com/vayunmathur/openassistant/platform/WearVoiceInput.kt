package com.vayunmathur.openassistant.platform

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.vayunmathur.library.log.Log

/**
 * Watch microphone input through the system speech recognizer
 * ([SpeechRecognizer]) — the same service surface the repo's `speech`
 * app serves with offline Whisper when it is the device's recognition
 * service, and the platform recognizer otherwise. This app ships no
 * recognizer of its own on the watch: the Gemma audio tower stays on
 * the phone, and a 32-bit watch cannot carry the Whisper GPU stack.
 *
 * Availability is checked, never assumed: [isAvailable] mirrors
 * [SpeechRecognizer.isRecognitionAvailable], and a recognizer that
 * cannot be created (no recognition service on the device) reports
 * [Callbacks.onUnavailable] so the UI degrades honestly instead of
 * faking a listening state. Partial results stream to
 * [Callbacks.onPartial]; exactly one of [Callbacks.onFinal] /
 * [Callbacks.onError] terminates a session.
 *
 * Must be created, started and destroyed on the main thread
 * (SpeechRecognizer's contract); the Wear UI does so.
 */
class WearVoiceInput(
    context: Context,
    private val callbacks: Callbacks,
) {
    /** Terminal and streaming callbacks for one recognition session. */
    interface Callbacks {
        fun onPartial(text: String)

        fun onFinal(text: String)

        fun onError(message: String)

        fun onUnavailable()
    }

    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null

    /** True when the device reports any recognition service at all. */
    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(appContext)

    /** Starts one listening session; false (via [Callbacks.onUnavailable]) when no recognizer can be created. */
    fun start() {
        stop()
        val created =
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && onDeviceAvailable()) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                }
            } catch (e: RuntimeException) {
                Log.error(TAG, "SpeechRecognizer creation failed", e)
                null
            }
        if (created == null) {
            callbacks.onUnavailable()
            return
        }
        recognizer = created
        created.setRecognitionListener(
            object : RecognitionListener {
                private var terminated = false

                private fun isCurrentSession(): Boolean = !terminated && recognizer === created

                override fun onReadyForSpeech(params: Bundle?) = Unit

                override fun onBeginningOfSpeech() = Unit

                override fun onRmsChanged(rmsdB: Float) = Unit

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!isCurrentSession()) return
                    val text =
                        partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                    if (text.isNotBlank()) callbacks.onPartial(text)
                }

                override fun onResults(results: Bundle?) {
                    if (!isCurrentSession()) return
                    terminated = true
                    val text =
                        results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                    stop()
                    callbacks.onFinal(text)
                }

                override fun onError(error: Int) {
                    if (!isCurrentSession()) return
                    terminated = true
                    stop()
                    callbacks.onError(messageFor(error))
                }

                override fun onEvent(
                    eventType: Int,
                    params: Bundle?,
                ) = Unit
            },
        )
        val intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
        try {
            created.startListening(intent)
        } catch (e: RuntimeException) {
            Log.error(TAG, "startListening failed", e)
            stop()
            callbacks.onUnavailable()
        }
    }

    /** Stops capture and releases the recognizer; safe to call repeatedly. */
    fun stop() {
        try {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (e: RuntimeException) {
            Log.error(TAG, "recognizer teardown failed", e)
        }
        recognizer = null
    }

    private fun onDeviceAvailable(): Boolean =
        try {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
        } catch (e: RuntimeException) {
            false
        }

    private fun messageFor(error: Int): String =
        when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "Microphone error. Please try again."
            SpeechRecognizer.ERROR_CLIENT -> "Speech recognition stopped. Tap the mic and try again."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed to ask by voice."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "Speech recognition needs a connection right now and none is available."
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                "No speech recognized. Tap the mic and try again."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The recognizer is busy. Wait a moment and try again."
            SpeechRecognizer.ERROR_SERVER -> "Speech recognition is unavailable on this watch."
            else -> "Speech recognition failed. Tap the mic and try again."
        }

    private companion object {
        const val TAG = "WearVoiceInput"
    }
}
