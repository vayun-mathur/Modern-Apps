package com.vayunmathur.speech.intents

import android.content.Intent
import android.speech.tts.TextToSpeech
import com.vayunmathur.speech.domain.SupertonicVoices

/**
 * Validated IPC contract for [com.vayunmathur.speech.service.CheckVoiceDataActivity].
 *
 * Validates the incoming action and constructs the `CHECK_TTS_DATA` result intent without
 * echoing any caller-supplied extras.
 */
object CheckVoiceDataIntentContract {
    /**
     * Accept the standard `CHECK_TTS_DATA` action or an empty/null action (used by direct
     * component launches and tests), and reject unrelated actions.
     */
    fun isAccepted(intent: Intent?): Boolean {
        val action = intent?.action ?: return true
        return action == TextToSpeech.Engine.ACTION_CHECK_TTS_DATA
    }

    /** Build the `(resultCode, resultIntent)` pair for the bundled voice catalog. */
    fun buildResult(bundlePresent: Boolean): Pair<Int, Intent> {
        val all = ArrayList(SupertonicVoices.ALL.map { "${it.iso3}-${it.iso3Country}" })
        val data =
            Intent().apply {
                putStringArrayListExtra(
                    TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES,
                    if (bundlePresent) all else ArrayList(),
                )
                putStringArrayListExtra(
                    TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES,
                    if (bundlePresent) ArrayList() else all,
                )
            }
        val code =
            if (bundlePresent) {
                TextToSpeech.Engine.CHECK_VOICE_DATA_PASS
            } else {
                TextToSpeech.Engine.CHECK_VOICE_DATA_FAIL
            }
        return code to data
    }
}
