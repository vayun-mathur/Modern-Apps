package com.vayunmathur.flashcards.platform

import android.content.Context
import android.speech.tts.TextToSpeech
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import java.util.Locale

/**
 * A thin wrapper over [TextToSpeech] for reading card text aloud. Mirrors the
 * pattern used by `:translate`'s `TtsSpeaker`: the engine initialises
 * asynchronously, so requests made before it is ready are queued and replayed on
 * init. Uses the device's default locale. Call [shutdown] when the owner
 * (ViewModel) is cleared, and [stop] when the review screen leaves composition.
 */
class TtsSpeaker(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()
    private var ready = false
    private var initFailed = false
    private var isShutdown = false
    private var pending: String? = null

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        var toSpeak: String? = null
        var notifyUnavailable = false
        synchronized(lock) {
            if (isShutdown) return@TextToSpeech
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                toSpeak = pending
                pending = null
            } else {
                initFailed = true
                notifyUnavailable = pending != null
                pending = null
            }
        }
        if (status == TextToSpeech.SUCCESS) {
            setLocaleSafe()
            toSpeak?.let { speakNow(it) }
        } else {
            Log.error(TAG, "TextToSpeech init failed with status=$status")
            if (notifyUnavailable) {
                AppMessages.show(appContext.getString(R.string.tts_unavailable))
            }
        }
    }

    /** Speaks [text], flushing anything currently playing. Blank input is a no-op. */
    fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val shouldSpeakNow: Boolean
        val failed: Boolean
        synchronized(lock) {
            if (isShutdown) return
            failed = initFailed
            if (failed) {
                shouldSpeakNow = false
            } else if (!ready) {
                pending = clean
                shouldSpeakNow = false
            } else {
                shouldSpeakNow = true
            }
        }
        if (failed) {
            AppMessages.show(appContext.getString(R.string.tts_unavailable))
            return
        }
        if (shouldSpeakNow) speakNow(clean)
    }

    private fun setLocaleSafe() {
        try {
            tts.language = Locale.getDefault()
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "Failed to set TTS locale", e)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "TTS engine not ready while setting locale", e)
        }
    }

    private fun speakNow(text: String) {
        try {
            val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
            if (result == TextToSpeech.ERROR) {
                Log.error(TAG, "TextToSpeech.speak returned ERROR")
                AppMessages.show(appContext.getString(R.string.tts_unavailable))
            }
        } catch (e: IllegalStateException) {
            Log.error(TAG, "TextToSpeech.speak threw", e)
            AppMessages.show(appContext.getString(R.string.tts_unavailable))
        } catch (e: SecurityException) {
            Log.error(TAG, "TextToSpeech.speak denied", e)
            AppMessages.show(appContext.getString(R.string.tts_unavailable))
        }
    }

    fun stop() {
        synchronized(lock) {
            pending = null
            if (isShutdown) return
        }
        try {
            tts.stop()
        } catch (e: IllegalStateException) {
            Log.error(TAG, "TextToSpeech.stop threw", e)
        }
    }

    fun shutdown() {
        synchronized(lock) {
            if (isShutdown) return
            isShutdown = true
            ready = false
            pending = null
        }
        try {
            tts.stop()
        } catch (e: IllegalStateException) {
            Log.error(TAG, "TextToSpeech.stop threw during shutdown", e)
        }
        try {
            tts.shutdown()
        } catch (e: IllegalStateException) {
            Log.error(TAG, "TextToSpeech.shutdown threw", e)
        }
    }

    private companion object {
        const val TAG = "TtsSpeaker"
        const val UTTERANCE_ID = "flashcards_tts"
    }
}
