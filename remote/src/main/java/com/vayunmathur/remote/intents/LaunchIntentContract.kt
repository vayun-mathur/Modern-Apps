package com.vayunmathur.remote.intents

import android.content.Intent

/** Validated launch requests for [com.vayunmathur.remote.MainActivity]. */
sealed interface LaunchIntentRequest {
    data object None : LaunchIntentRequest

    data class OpenDevice(
        val deviceId: String,
    ) : LaunchIntentRequest
}

/** Validates incoming launcher and Quick Settings tile intents. */
object LaunchIntentContract {
    const val EXTRA_DEVICE_ID = "com.vayunmathur.remote.extra.DEVICE_ID"
    private const val MAX_DEVICE_ID_LENGTH = 260

    fun parse(intent: Intent?): LaunchIntentRequest {
        val raw = intent?.getStringExtra(EXTRA_DEVICE_ID)?.trim() ?: return LaunchIntentRequest.None
        if (raw.isEmpty() || raw.length > MAX_DEVICE_ID_LENGTH) return LaunchIntentRequest.None
        return LaunchIntentRequest.OpenDevice(raw)
    }
}
