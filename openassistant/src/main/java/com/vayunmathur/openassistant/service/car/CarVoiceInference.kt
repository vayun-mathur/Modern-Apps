package com.vayunmathur.openassistant.service.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import com.vayunmathur.library.downloadservice.ModelUrls
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ml.GEMMA4_EXPECTED_BYTES
import com.vayunmathur.library.ml.Gemma4Handle
import com.vayunmathur.library.util.SecureResultReceiver
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.intents.InferenceRequestContract
import com.vayunmathur.openassistant.util.InferenceService
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Outcome of one car voice inference turn via [InferenceService]. */
internal sealed interface CarInferenceOutcome {
    /** Engine produced a reply string ready for spoken TTS formatting. */
    data class Reply(
        val text: String,
    ) : CarInferenceOutcome

    /** Turn timed out, failed, or required on-phone confirmation. */
    data class Failure(
        val spokenPrompt: String,
    ) : CarInferenceOutcome
}

private const val TAG = "CarVoiceInference"
private const val RESULT_OK_CODE = 0
private const val INFERENCE_SAFETY_TIMEOUT_MILLIS = 330_000L

/** True when every required on-device Gemma 4 model file is present at full size. */
internal fun isCarModelDownloaded(context: Context): Boolean {
    val dir = ModelUrls.GemmaMaml.modelDir(context)
    if (!dir.isDirectory) return false
    return Gemma4Handle.FILES.all { name ->
        val file = File(dir, name)
        val expected = GEMMA4_EXPECTED_BYTES[name] ?: 1L
        file.isFile && file.length() >= expected
    }
}

/**
 * Runs one ephemeral, tool-enabled car voice query through [InferenceService]
 * with [InferenceRequestContract.EXTRA_CAR_VOICE_QUERY] set so the model gets
 * concise spoken-mode guidance and `WRITE_CONFIRM` tools never execute silently.
 */
internal suspend fun runCarVoiceInference(
    context: Context,
    transcript: String,
): CarInferenceOutcome {
    val appContext = context.applicationContext
    val outcome =
        withTimeoutOrNull(INFERENCE_SAFETY_TIMEOUT_MILLIS) {
            dispatchCarInference(appContext, transcript)
        }
    return outcome ?: CarInferenceOutcome.Failure(appContext.getString(R.string.car_voice_tts_timeout))
}

private suspend fun dispatchCarInference(
    appContext: Context,
    transcript: String,
): CarInferenceOutcome =
    suspendCancellableCoroutine { cont ->
        val receiver =
            SecureResultReceiver(Handler(Looper.getMainLooper())) { code, data ->
                if (!cont.isActive) return@SecureResultReceiver
                if (code == RESULT_OK_CODE) {
                    val reply = data?.getString("text_result").orEmpty()
                    if (reply.isBlank()) {
                        cont.resumeWith(
                            Result.success(
                                CarInferenceOutcome.Failure(
                                    appContext.getString(R.string.car_voice_tts_empty_reply),
                                ),
                            ),
                        )
                    } else {
                        cont.resumeWith(Result.success(CarInferenceOutcome.Reply(reply)))
                    }
                } else {
                    val error =
                        data
                            ?.getString("error")
                            ?.takeIf { it.isNotBlank() }
                            ?: appContext.getString(R.string.car_voice_tts_failed)
                    cont.resumeWith(Result.success(CarInferenceOutcome.Failure(error)))
                }
            }
        val intent =
            Intent().apply {
                component = ComponentName(appContext.packageName, InferenceService::class.java.name)
                putExtra(InferenceRequestContract.EXTRA_USER_TEXT, transcript)
                putExtra(InferenceRequestContract.EXTRA_CAR_VOICE_QUERY, true)
                putExtra(InferenceRequestContract.EXTRA_RECEIVER, receiver.forIpc())
            }
        try {
            appContext.startForegroundService(intent)
        } catch (expected: SecurityException) {
            Log.error(TAG, "Security failure starting InferenceService for car voice", expected)
            if (cont.isActive) {
                cont.resumeWith(
                    Result.success(
                        CarInferenceOutcome.Failure(appContext.getString(R.string.car_voice_tts_failed)),
                    ),
                )
            }
        } catch (expected: IllegalStateException) {
            Log.error(TAG, "Failed to start InferenceService for car voice", expected)
            if (cont.isActive) {
                cont.resumeWith(
                    Result.success(
                        CarInferenceOutcome.Failure(appContext.getString(R.string.car_voice_tts_failed)),
                    ),
                )
            }
        }
    }

// Strips the subclass name from the parcel so InferenceService unmarshals only
// the framework ResultReceiver while preserving callback delivery to this process.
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
