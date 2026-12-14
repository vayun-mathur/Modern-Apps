package com.vayunmathur.openassistant.service

import android.service.voice.VoiceInteractionService
import com.vayunmathur.library.log.Log

/**
 * Entry point that registers OpenAssistant as a system voice interaction (digital
 * assistant) provider. It does almost nothing itself: the platform binds this
 * service to discover the app as an assistant, then routes each assist gesture to
 * [OpenAssistantSessionService] (declared in @xml/voice_interaction_service), which
 * spawns an [OpenAssistantSession] to actually receive the screen's AssistStructure.
 */
class OpenAssistantVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        Log.debug(TAG, "VoiceInteractionService ready")
        // Being bound at all means OpenAssistant is the active assistant, so
        // this is where the DSP wake word (if opted in) gets its detector.
        WakeWordController.attach(this)
    }

    override fun onDestroy() {
        WakeWordController.detach(this)
        super.onDestroy()
    }

    /** Shared constants and helpers for OpenAssistantVoiceInteractionService. */
    companion object {
        private const val TAG = "OAVoiceInteraction"
    }
}
