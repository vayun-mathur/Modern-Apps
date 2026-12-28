package com.vayunmathur.openassistant.intents

import android.content.Intent
import android.net.Uri
import android.os.ResultReceiver
import androidx.core.content.IntentCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.SecureResultReceiver

/**
 * Validated IPC contract for exported [com.vayunmathur.openassistant.util.InferenceService].
 *
 * Extras arrive across process boundaries from same-signature peer apps and Wear sync; bad
 * parcelables or mistyped extras are caught here and surfaced as typed parse outcomes instead
 * of crashing the service process.
 */
internal object InferenceRequestContract {
    private const val TAG = "InferenceRequestContract"

    const val EXTRA_RECEIVER: String = "RECEIVER"
    const val EXTRA_CONVERSATION_ID: String = "conversation_id"
    const val EXTRA_USER_MESSAGE_ID: String = "user_message_id"
    const val EXTRA_USER_TEXT: String = "user_text"
    const val EXTRA_AUDIO_PATH: String = "audio_path"
    const val EXTRA_SCHEMA: String = "schema"
    const val EXTRA_IMAGE_URIS: String = "image_uris"
    const val EXTRA_IMAGE_PATHS: String = "image_paths"
    const val EXTRA_WEAR_QUERY: String = "wear_query"
    const val EXTRA_CAR_VOICE_QUERY: String = "car_voice_query"

    /** Typed outcome of validating an incoming `InferenceService` start intent. */
    sealed interface ParseResult {
        /** Null start intent (e.g. sticky restart); nothing to enqueue. */
        data object Empty : ParseResult

        /** The `RECEIVER` extra itself could not be unmarshalled; drop silently after logging. */
        data object UnreadableReceiver : ParseResult

        /** Another extra failed to unmarshal; answer [receiver] with an error if present. */
        data class UnreadableExtras(
            val receiver: ResultReceiver?,
        ) : ParseResult

        /** Validated extras ready for dispatch. */
        data class Valid(
            val receiver: ResultReceiver?,
            val conversationId: Long,
            val userMessageId: Long,
            val userText: String,
            val audioPath: String?,
            val schema: String?,
            val imageUris: List<Uri>,
            val staticImagePaths: List<String>,
            val isWearQuery: Boolean,
            val isCarVoiceQuery: Boolean = false,
        ) : ParseResult
    }

    /** Parses and validates [intent] extras defensively. */
    fun parse(intent: Intent?): ParseResult {
        if (intent == null) return ParseResult.Empty
        intent.setExtrasClassLoader(SecureResultReceiver::class.java.classLoader)

        val receiver =
            try {
                IntentCompat.getParcelableExtra(intent, EXTRA_RECEIVER, ResultReceiver::class.java)
            } catch (expected: RuntimeException) {
                Log.error(TAG, "Unreadable RECEIVER extra; dropping request", expected)
                return ParseResult.UnreadableReceiver
            }

        return try {
            ParseResult.Valid(
                receiver = receiver,
                conversationId = intent.getLongExtra(EXTRA_CONVERSATION_ID, -1L),
                userMessageId = intent.getLongExtra(EXTRA_USER_MESSAGE_ID, -1L),
                userText = intent.getStringExtra(EXTRA_USER_TEXT) ?: "",
                audioPath = intent.getStringExtra(EXTRA_AUDIO_PATH),
                schema = intent.getStringExtra(EXTRA_SCHEMA),
                imageUris =
                    IntentCompat
                        .getParcelableArrayListExtra(intent, EXTRA_IMAGE_URIS, Uri::class.java)
                        .orEmpty(),
                staticImagePaths = intent.getStringArrayExtra(EXTRA_IMAGE_PATHS)?.toList().orEmpty(),
                isWearQuery = intent.getBooleanExtra(EXTRA_WEAR_QUERY, false),
                isCarVoiceQuery = intent.getBooleanExtra(EXTRA_CAR_VOICE_QUERY, false),
            )
        } catch (expected: RuntimeException) {
            Log.error(TAG, "Unreadable intent extras; dropping request", expected)
            ParseResult.UnreadableExtras(receiver)
        }
    }
}
