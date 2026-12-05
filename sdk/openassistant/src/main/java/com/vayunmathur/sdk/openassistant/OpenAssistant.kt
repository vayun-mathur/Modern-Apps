package com.vayunmathur.sdk.openassistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Client for requesting on-device inference from the OpenAssistant app. */
class OpenAssistant(private val context: Context, private val timeoutMs: Long = 60_000L) {

    /** OpenAssistant service identity and default response schema. */
    companion object {
        private const val OA_PACKAGE = "com.vayunmathur.openassistant"
        private const val OA_SERVICE = "$OA_PACKAGE.util.InferenceService"
        private const val DEFAULT_SCHEMA =
            """{"type":"object","properties":{"response":{"type":"string"}},"required":["response"]}"""
    }

    suspend fun generate(prompt: String): String {
        if (!isAvailable()) throw AssistantNotInstalledException()
        return withTimeout(timeoutMs) {
            dispatchInference(prompt, schema = null)
        }
    }

    suspend fun generateJson(prompt: String, schema: String): String {
        if (!isAvailable()) throw AssistantNotInstalledException()
        return withTimeout(timeoutMs) {
            dispatchInference(prompt, schema)
        }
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
        return withTimeout(timeoutMs) {
            dispatchInference(prompt, schema, imagePaths)
        }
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
                if (code == 0) {
                    val result = data?.getString("json_result") ?: ""
                    cont.resume(result)
                } else {
                    val error = data?.getString("error") ?: "Inference failed"
                    cont.resumeWithException(AssistantException(error))
                }
            }

            val intent = Intent().apply {
                component = ComponentName(OA_PACKAGE, OA_SERVICE)
                putExtra("user_text", prompt)
                putExtra("schema", schema ?: DEFAULT_SCHEMA)
                if (imagePaths.isNotEmpty()) putExtra("image_paths", imagePaths.toTypedArray())
                putExtra("RECEIVER", receiver as ResultReceiver)
            }

            try {
                context.startForegroundService(intent)
            } catch (e: SecurityException) {
                val message = "Failed to start InferenceService: ${e.message}"
                cont.resumeWithException(AssistantException(message))
            } catch (e: IllegalStateException) {
                val message = "Failed to start InferenceService: ${e.message}"
                cont.resumeWithException(AssistantException(message))
            }
        }
}
