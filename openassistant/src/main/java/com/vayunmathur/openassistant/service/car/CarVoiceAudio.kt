package com.vayunmathur.openassistant.service.car

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.vayunmathur.library.log.Log
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Owns Android Auto audio focus, [SpeechRecognizer], and [TextToSpeech] for
 * [CarVoiceController].
 *
 * Uses `USAGE_ASSISTANT` + `CONTENT_TYPE_SPEECH` with
 * `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` so car media ducks smoothly while
 * listening or speaking and resumes cleanly on completion, stop, or teardown.
 */
internal class CarVoiceAudio(
    context: Context,
    private val callbacks: Callbacks,
) : TextToSpeech.OnInitListener {
    /** Main-thread callbacks delivered to [CarVoiceController]. */
    interface Callbacks {
        fun onSpeechResult(transcript: String)

        fun onSpeechError(errorCode: Int)

        fun onSpeechUnavailable()

        fun onTtsDone()

        fun onTtsFailed()

        fun onAudioFocusLost()
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val utteranceSeq = AtomicLong(0L)

    private val assistantAttributes: AudioAttributes =
        AudioAttributes
            .Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

    private val audioManager: AudioManager? =
        runCatching { appContext.getSystemService(AudioManager::class.java) }.getOrNull()

    private val focusChangeListener =
        AudioManager.OnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS ||
                change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
            ) {
                mainHandler.post { if (!destroyed) callbacks.onAudioFocusLost() }
            }
        }

    private var focusRequest: AudioFocusRequest? = null
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsInitCompleted = false
    private var ttsReady = false
    private var pendingUtterance: String? = null
    private var destroyed = false

    @Volatile
    private var activeUtteranceId: String? = null

    init {
        tts =
            runCatching { TextToSpeech(appContext, this) }
                .onFailure {
                    Log.error(TAG, "TextToSpeech init failed", it)
                    ttsInitCompleted = true
                }.getOrNull()
    }

    /** Starts one voice-only speech recognition capture with transient audio focus. */
    fun startListening(): Boolean {
        if (destroyed || !SpeechRecognizer.isRecognitionAvailable(appContext)) {
            callbacks.onSpeechUnavailable()
            return false
        }
        val created = createRecognizer()
        if (created == null) {
            callbacks.onSpeechUnavailable()
            return false
        }
        requestAudioFocus()
        recognizer = created
        created.setRecognitionListener(buildRecognitionListener(created))
        val intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
        return try {
            created.startListening(intent)
            true
        } catch (expected: RuntimeException) {
            Log.error(TAG, "SpeechRecognizer startListening failed", expected)
            stopRecognizer()
            abandonAudioFocus()
            callbacks.onSpeechUnavailable()
            false
        }
    }

    /** Speaks [text] aloud on the assistant audio stream, ducking car media. */
    fun speak(text: String) {
        if (destroyed || text.isBlank()) return
        requestAudioFocus()
        if (!ttsInitCompleted) {
            pendingUtterance = text
            return
        }
        if (!ttsReady) {
            abandonAudioFocus()
            callbacks.onTtsFailed()
            return
        }
        speakWithReadyTts(text)
    }

    /** Stops active speech capture and TTS playback, optionally releasing audio focus. */
    fun stopAll(abandonFocus: Boolean) {
        stopRecognizer()
        pendingUtterance = null
        activeUtteranceId = null
        runCatching { tts?.stop() }.onFailure { Log.error(TAG, "Car TTS stop failed", it) }
        if (abandonFocus) abandonAudioFocus()
    }

    /** Tears down recognizer, TTS engine, and audio focus permanently. */
    fun destroy() {
        destroyed = true
        stopAll(abandonFocus = true)
        val engine = tts
        tts = null
        ttsReady = false
        runCatching {
            engine?.stop()
            engine?.shutdown()
        }.onFailure { Log.error(TAG, "TextToSpeech shutdown failed", it) }
    }

    override fun onInit(status: Int) {
        mainHandler.post {
            if (destroyed) return@post
            ttsInitCompleted = true
            val engine = tts
            if (status != TextToSpeech.SUCCESS || engine == null) {
                Log.status(TAG, "Car TTS init failed with status $status")
                ttsReady = false
                failPendingUtterance()
                return@post
            }
            runCatching { engine.setAudioAttributes(assistantAttributes) }
            val langResult =
                runCatching { engine.setLanguage(Locale.getDefault()) }
                    .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            ttsReady =
                langResult != TextToSpeech.LANG_MISSING_DATA &&
                langResult != TextToSpeech.LANG_NOT_SUPPORTED
            if (!ttsReady) {
                Log.status(TAG, "Car TTS has no voice for current locale")
                failPendingUtterance()
                return@post
            }
            engine.setOnUtteranceProgressListener(buildUtteranceListener())
            val queued = pendingUtterance
            pendingUtterance = null
            if (!queued.isNullOrBlank()) {
                speakWithReadyTts(queued)
            }
        }
    }

    private fun failPendingUtterance() {
        val hadPending = pendingUtterance != null
        pendingUtterance = null
        if (hadPending) {
            abandonAudioFocus()
            callbacks.onTtsFailed()
        }
    }

    private fun speakWithReadyTts(text: String) {
        val engine = tts ?: return
        val id = "$UTTERANCE_PREFIX-${utteranceSeq.incrementAndGet()}"
        activeUtteranceId = id
        val code =
            runCatching { engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) }
                .onFailure { Log.error(TAG, "Car TTS speak failed", it) }
                .getOrDefault(TextToSpeech.ERROR)
        if (code != TextToSpeech.SUCCESS) {
            activeUtteranceId = null
            abandonAudioFocus()
            callbacks.onTtsFailed()
        }
    }

    private fun buildUtteranceListener(): UtteranceProgressListener =
        object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                if (utteranceId == null || utteranceId != activeUtteranceId) return
                mainHandler.post {
                    if (utteranceId != activeUtteranceId) return@post
                    activeUtteranceId = null
                    abandonAudioFocus()
                    if (!destroyed) callbacks.onTtsDone()
                }
            }

            @Deprecated("Legacy TTS error callback")
            override fun onError(utteranceId: String?) = handleTtsError(utteranceId)

            override fun onError(
                utteranceId: String?,
                errorCode: Int,
            ) = handleTtsError(utteranceId)
        }

    private fun handleTtsError(utteranceId: String?) {
        if (utteranceId == null || utteranceId != activeUtteranceId) return
        mainHandler.post {
            if (utteranceId != activeUtteranceId) return@post
            activeUtteranceId = null
            abandonAudioFocus()
            if (!destroyed) callbacks.onTtsFailed()
        }
    }

    private fun createRecognizer(): SpeechRecognizer? =
        try {
            if (isOnDeviceAvailable()) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }
        } catch (expected: RuntimeException) {
            Log.error(TAG, "SpeechRecognizer creation failed", expected)
            null
        }

    private fun isOnDeviceAvailable(): Boolean =
        runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false)

    private fun buildRecognitionListener(owned: SpeechRecognizer): RecognitionListener =
        object : RecognitionListener {
            private var terminated = false

            private fun active(): Boolean = !terminated && !destroyed && recognizer === owned

            override fun onReadyForSpeech(params: Bundle?) = Unit

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) = Unit

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onPartialResults(partialResults: Bundle?) = Unit

            override fun onEvent(
                eventType: Int,
                params: Bundle?,
            ) = Unit

            override fun onResults(results: Bundle?) {
                if (!active()) return
                terminated = true
                val transcript =
                    results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                        .trim()
                stopRecognizer()
                abandonAudioFocus()
                callbacks.onSpeechResult(transcript)
            }

            override fun onError(error: Int) {
                if (!active()) return
                terminated = true
                stopRecognizer()
                abandonAudioFocus()
                callbacks.onSpeechError(error)
            }
        }

    private fun stopRecognizer() {
        val active = recognizer
        recognizer = null
        if (active == null) return
        runCatching {
            active.stopListening()
            active.cancel()
            active.destroy()
        }.onFailure { Log.error(TAG, "SpeechRecognizer teardown failed", it) }
    }

    private fun requestAudioFocus() {
        val manager = audioManager ?: return
        if (focusRequest != null) return
        val req =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(assistantAttributes)
                .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
                .build()
        runCatching { manager.requestAudioFocus(req) }
            .onSuccess { focusRequest = req }
            .onFailure { Log.error(TAG, "requestAudioFocus failed", it) }
    }

    private fun abandonAudioFocus() {
        val manager = audioManager ?: return
        val req = focusRequest ?: return
        focusRequest = null
        runCatching { manager.abandonAudioFocusRequest(req) }
            .onFailure { Log.error(TAG, "abandonAudioFocusRequest failed", it) }
    }

    private companion object {
        const val TAG = "CarVoiceAudio"
        const val UTTERANCE_PREFIX = "openassistant-car-voice"
    }
}
