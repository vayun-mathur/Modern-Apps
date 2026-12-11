package com.vayunmathur.openassistant.service

import android.content.Intent
import android.os.RemoteException
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import com.vayunmathur.library.log.Log

/**
 * Minimal no-op recognition service. It exists solely because the
 * `recognitionService` attribute in @xml/voice_interaction_service is REQUIRED by
 * the platform for a voice interaction service — OpenAssistant does not perform
 * on-device ASR here, so every listen request is immediately failed.
 */
class StubRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        try {
            listener?.error(SpeechRecognizer.ERROR_CLIENT)
        } catch (expected: RemoteException) {
            Log.debug(TAG, "Recognition client disconnected before error callback", expected)
        }
    }

    override fun onStopListening(listener: Callback?) = Unit

    override fun onCancel(listener: Callback?) = Unit

    private companion object {
        const val TAG = "StubRecognitionService"
    }
}
