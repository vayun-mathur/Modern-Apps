package com.vayunmathur.openassistant.platform

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.vayunmathur.library.log.Log
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Spoken answers on the watch through the system text-to-speech engine
 * ([TextToSpeech]). The watch's bundled engine (Pico / Google TTS on
 * Wear OS) does the synthesis; this app ships no voices of its own.
 *
 * Availability is checked, never assumed: initialisation is
 * asynchronous, so [speak] before the engine reports ready (or on a
 * watch with no TTS engine / no voice for the locale) returns false and
 * the caller keeps the answer readable on screen instead of claiming
 * it was spoken. Exactly one of [Callbacks.onDone] /
 * [Callbacks.onError] fires per utterance that actually starts.
 *
 * Must be used on the main thread; the Wear UI does so.
 */
class WearVoiceOutput(
    context: Context,
    private val callbacks: Callbacks,
) : TextToSpeech.OnInitListener {
    /** Utterance lifecycle callbacks. */
    interface Callbacks {
        fun onDone()

        fun onError(message: String)
    }

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext, this)
    private val utteranceSeq = AtomicLong(0L)

    @Volatile
    private var activeUtteranceId: String? = null

    @Volatile
    private var ready = false

    @Volatile
    private var shutDown = false

    override fun onInit(status: Int) {
        if (shutDown) return
        if (status != TextToSpeech.SUCCESS) {
            Log.status(TAG, "TTS init failed with status $status")
            ready = false
            return
        }
        val languageResult =
            try {
                tts.setLanguage(Locale.getDefault())
            } catch (e: RuntimeException) {
                Log.error(TAG, "TTS setLanguage failed", e)
                TextToSpeech.LANG_NOT_SUPPORTED
            }
        if (shutDown) return
        ready = languageResult != TextToSpeech.LANG_MISSING_DATA &&
            languageResult != TextToSpeech.LANG_NOT_SUPPORTED
        if (ready) {
            tts.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == null || utteranceId != activeUtteranceId) return
                        activeUtteranceId = null
                        callbacks.onDone()
                    }

                    @Deprecated("Legacy error callback")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == null || utteranceId != activeUtteranceId) return
                        activeUtteranceId = null
                        callbacks.onError("Speech output failed. The answer is on screen.")
                    }

                    override fun onError(
                        utteranceId: String?,
                        errorCode: Int,
                    ) {
                        if (utteranceId == null || utteranceId != activeUtteranceId) return
                        activeUtteranceId = null
                        callbacks.onError("Speech output failed. The answer is on screen.")
                    }
                },
            )
        } else {
            Log.status(TAG, "TTS has no voice for the current locale")
        }
    }

    /** True once the engine is initialised with a usable voice. */
    fun isReady(): Boolean = ready && !shutDown

    /**
     * Speaks [text]; false when the engine is not ready (the caller then
     * keeps the answer as a readable caption — output degrades to text,
     * never to a fake "spoken" claim).
     */
    fun speak(text: String): Boolean {
        if (shutDown || !ready || text.isBlank()) return false
        val id = "$UTTERANCE_ID-${utteranceSeq.incrementAndGet()}"
        activeUtteranceId = id
        val result =
            try {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
            } catch (e: RuntimeException) {
                activeUtteranceId = null
                Log.error(TAG, "TTS speak failed", e)
                return false
            }
        if (result != TextToSpeech.SUCCESS) {
            activeUtteranceId = null
            return false
        }
        return true
    }

    /** Stops any current utterance (tap-to-stop while speaking). */
    fun stop() {
        activeUtteranceId = null
        try {
            tts.stop()
        } catch (e: RuntimeException) {
            Log.error(TAG, "TTS stop failed", e)
        }
    }

    /** Releases the engine; the owning screen calls this when it leaves. */
    fun shutdown() {
        shutDown = true
        ready = false
        activeUtteranceId = null
        try {
            tts.stop()
            tts.shutdown()
        } catch (e: RuntimeException) {
            Log.error(TAG, "TTS shutdown failed", e)
        }
    }

    private companion object {
        const val TAG = "WearVoiceOutput"
        const val UTTERANCE_ID = "openassistant-wear-answer"
    }
}
