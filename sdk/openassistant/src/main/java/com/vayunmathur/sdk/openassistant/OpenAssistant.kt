package com.vayunmathur.sdk.openassistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Client for requesting on-device inference from the OpenAssistant app. */
class OpenAssistant(private val context: Context, private val timeoutMs: Long = DEFAULT_TIMEOUT_MS) {

    /** OpenAssistant service identity and default response schema. */
    companion object {
        /**
         * Default per-call budget. The OpenAssistant InferenceService allows
         * an intent (structured) inference up to 300 s — the same budget its
         * own chat turns get (STANDARD_INFERENCE_TIMEOUT_MILLIS there) —
         * because a vision encode plus up to 1,024 greedy tokens on device
         * routinely takes well over a minute. This default sits 30 s above
         * the service budget so the service's own timeout error normally
         * arrives first; this timeout is only the last resort for when the
         * service never answers at all (process killed mid-inference, a
         * request dropped before queueing), and it must still terminate the
         * call with an explicit error instead of silence.
         */
        const val DEFAULT_TIMEOUT_MS = 330_000L

        private const val OA_PACKAGE = "com.vayunmathur.openassistant"
        private const val OA_SERVICE = "$OA_PACKAGE.util.InferenceService"
        private const val DEFAULT_SCHEMA =
            """{"type":"object","properties":{"response":{"type":"string"}},"required":["response"]}"""
    }

    suspend fun generate(prompt: String): String {
        if (!isAvailable()) throw AssistantNotInstalledException()
        return awaitInference { dispatchInference(prompt, schema = null) }
    }

    suspend fun generateJson(prompt: String, schema: String): String {
        if (!isAvailable()) throw AssistantNotInstalledException()
        return awaitInference { dispatchInference(prompt, schema) }
    }

    /**
     * Structured extraction from on-device images. [imagePaths] are absolute
     * paths readable by this app; InferenceService re-encodes them through
     * its vision tower (budget fallback is provider-side). Fails with
     * [AssistantException] when the model is not downloaded/available — the
     * caller must surface that and write nothing.
     */
    suspend fun generateJsonWithImages(prompt: String, schema: String, imagePaths: List<String>): String {
        if (!isAvailable()) throw AssistantNotInstalledException()
        return awaitInference { dispatchInference(prompt, schema, imagePaths) }
    }

    /**
     * Every call terminates: a result, the service's [AssistantException],
     * or — when the service never answers (killed mid-inference, request
     * dropped before queueing) — an [AssistantException] saying it did not
     * respond in time. Never a raw timeout the caller cannot phrase, and
     * never an indefinite wait.
     */
    private suspend fun awaitInference(block: suspend () -> String): String =
        try {
            withTimeout(timeoutMs) { block() }
        } catch (e: TimeoutCancellationException) {
            throw AssistantException(
                "OpenAssistant did not respond within ${timeoutMs / 1_000} seconds. " +
                    "Its model may still be loading or the OpenAssistant app may have been stopped.",
            )
        }

    fun isAvailable(): Boolean {
        return try {
            context.packageManager.getPackageInfo(OA_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    suspend fun close() {
        // No persistent connection to clean up; reserved for future use.
    }

    private suspend fun dispatchInference(
        prompt: String,
        schema: String?,
        imagePaths: List<String> = emptyList(),
    ): String =
        suspendCancellableCoroutine { cont ->
            val receiver = SecureResultReceiver(Handler(Looper.getMainLooper())) { code, data ->
                if (!cont.isActive) return@SecureResultReceiver
                try {
                    cont.resume(decodeInferenceResult(code, data))
                } catch (e: AssistantException) {
                    cont.resumeWithException(e)
                }
            }

            val intent = Intent().apply {
                component = ComponentName(OA_PACKAGE, OA_SERVICE)
                putExtra("user_text", prompt)
                putExtra("schema", schema ?: DEFAULT_SCHEMA)
                if (imagePaths.isNotEmpty()) putExtra("image_paths", imagePaths.toTypedArray())
                putExtra("RECEIVER", receiver.forIpc())
            }

            try {
                context.startForegroundService(intent)
            } catch (e: SecurityException) {
                val message = "Failed to start InferenceService: ${e.message}"
                if (cont.isActive) cont.resumeWithException(AssistantException(message))
            } catch (e: IllegalStateException) {
                val message = "Failed to start InferenceService: ${e.message}"
                if (cont.isActive) cont.resumeWithException(AssistantException(message))
            }
        }

    // Strips the subclass name from the parcel so the OpenAssistant app
    // (which does not ship this SDK's SecureResultReceiver, and must never
    // need to) can unmarshal it. Putting the SecureResultReceiver itself in
    // the intent wrote `com.vayunmathur.sdk.openassistant.SecureResultReceiver`
    // into the parcel; InferenceService.onStartCommand then died with
    // BadParcelableException: ClassNotFoundException when unmarshalling,
    // crashing the OpenAssistant process on every SDK call (health lab-PDF
    // import was the first caller to hit it). The parcel round-trip below
    // re-creates the receiver through ResultReceiver.CREATOR, so the wire
    // class is the framework's android.os.ResultReceiver while the binder
    // still forwards send() to this process's SecureResultReceiver callback.
    // Same pattern as library's IntentLauncher.forIpc.
    private fun ResultReceiver.forIpc(): ResultReceiver {
        val parcel = Parcel.obtain()
        try {
            writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return ResultReceiver.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }
}

/**
 * Maps an InferenceService result to the value the awaiting caller resumes
 * with: the `json_result` string on success (empty when the reply carries
 * no data), otherwise an [AssistantException] with the service's `error`
 * or the generic fallback. Split out so the mapping is unit-testable
 * without a live binder (Robolectric's parcel shadow drops it).
 */
internal fun decodeInferenceResult(resultCode: Int, resultData: Bundle?): String {
    if (resultCode == 0) return resultData?.getString("json_result") ?: ""
    throw AssistantException(resultData?.getString("error") ?: "Inference failed")
}
