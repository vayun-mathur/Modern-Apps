package com.vayunmathur.openassistant.service

import android.service.voice.AlwaysOnHotwordDetector
import android.service.voice.HotwordDetectedResult
import android.service.voice.HotwordDetectionService
import com.vayunmathur.library.log.Log

/**
 * Verification half of the DSP wake word: when the platform routes a
 * SoundTrigger detection through this service (the
 * `createAlwaysOnHotwordDetector(..., options, sharedMemory, ...)` path), it
 * hands us the trigger payload and waits for a verdict before telling
 * [OpenAssistantVoiceInteractionService].
 *
 * The DSP has already matched the keyphrase against its enrolled model, so
 * this confirms as-is; it is the seam where a second-stage verifier (e.g. a
 * speaker check) would reject false triggers without touching the DSP path.
 */
class OpenAssistantHotwordDetectionService : HotwordDetectionService() {
    override fun onDetect(
        eventPayload: AlwaysOnHotwordDetector.EventPayload,
        timeoutMillis: Long,
        callback: Callback,
    ) {
        Log.debug(TAG, "DSP hotword detection received; confirming")
        callback.onDetected(HotwordDetectedResult.Builder().build())
    }

    /** Shared constants and helpers for OpenAssistantHotwordDetectionService. */
    companion object {
        private const val TAG = "OA WakeWordVerify"
    }
}
