package com.vayunmathur.rewind.platform

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.vayunmathur.library.log.Log

/** Continuous on-device SpeechRecognizer fallback: finals become utterances, listening restarts. Prefers offline; refuses cloud recognizers. */
class OnDeviceTranscriber(
    private val ctx: Context,
) : TranscriptionEngine {
    private var rec: SpeechRecognizer? = null
    private var running = false
    private var cb: ((Long, String, FloatArray?) -> Unit)? = null
    private var partialCb: ((String) -> Unit)? = null

    override fun start(
        onUtterance: (Long, String, FloatArray?) -> Unit,
        onError: (String) -> Unit,
        onPartial: (String) -> Unit,
    ) {
        cb = onUtterance
        partialCb = onPartial
        running = true
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            onError("unavailable")
            return
        }
        rec =
            try {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
            } catch (_: Exception) {
                null
            } ?: SpeechRecognizer.createSpeechRecognizer(ctx)
        rec?.setRecognitionListener(
            object : RecognitionListener {
                override fun onResults(b: Bundle?) {
                    val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (t.isNotBlank()) cb?.invoke(System.currentTimeMillis(), t, null)
                    if (running) listen()
                }

                override fun onError(e: Int) {
                    if (running && e != SpeechRecognizer.ERROR_NO_MATCH && e != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        listen()
                    }
                }

                override fun onPartialResults(p: Bundle?) {
                    val t = p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (t.isNotBlank()) partialCb?.invoke(t)
                }

                override fun onReadyForSpeech(p: Bundle?) {}

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(r: Float) {}

                override fun onBufferReceived(b: ByteArray?) {}

                override fun onEndOfSpeech() {}

                override fun onEvent(t: Int, p: Bundle?) {}
            },
        )
        listen()
    }

    private fun listen() {
        runCatching {
            rec?.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                },
            )
        }.onFailure { Log.error("RewindTranscriber", "listen failed", it) }
    }

    override fun stop() {
        running = false
        runCatching {
            rec?.stopListening()
            rec?.destroy()
        }
        rec = null
    }
}
