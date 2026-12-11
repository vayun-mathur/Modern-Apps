package com.vayunmathur.speech.service

import android.app.Activity
import android.os.Bundle
import com.vayunmathur.library.log.Log
import com.vayunmathur.speech.intents.CheckVoiceDataIntentContract
import com.vayunmathur.speech.platform.SupertonicBundle

/**
 * Answers the framework's `CHECK_TTS_DATA` probe: the system TTS settings run this before letting
 * the user pick our engine, to learn which voices are installed.
 *
 * The answer must be in the ISO-3 form — `eng-USA`, `deu-DEU` — and it must agree with
 * `SupertonicTtsService.onGetVoices`, which publishes the same pairs. Both sides build the strings
 * from [com.vayunmathur.speech.domain.SupertonicVoices].
 */
class CheckVoiceDataActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!CheckVoiceDataIntentContract.isAccepted(intent)) {
            Log.status(TAG, "rejected unexpected action: ${intent?.action}")
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        val present = SupertonicBundle.isPresent(this)
        val (resultCode, data) = CheckVoiceDataIntentContract.buildResult(present)
        setResult(resultCode, data)
        finish()
    }

    private companion object {
        const val TAG = "CheckVoiceData"
    }
}
