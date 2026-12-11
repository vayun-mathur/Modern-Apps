package com.vayunmathur.openassistant.data

import android.content.Context
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.openassistant.util.DEFAULT_SYSTEM_PROMPT_TEXT

/**
 * Single preferences owner for OpenAssistant.
 *
 * Delegates to [DataStoreUtils] (backed by `datastore_default.preferences_pb` with
 * [androidx.datastore.core.handlers.ReplaceFileCorruptionHandler] returning empty preferences on
 * corruption) so corrupted or missing entries always recover cleanly to documented defaults.
 */
object OpenAssistantPrefs {
    /** DataStore key holding the user-editable chat system prompt. */
    const val KEY_SYSTEM_PROMPT: String = "system_prompt"

    /** Default chat system prompt when unset, blank, or recovered from corruption. */
    val defaultSystemPrompt: String
        get() = DEFAULT_SYSTEM_PROMPT_TEXT

    /** Shared [DataStoreUtils] handle for shared library gates such as model downloads. */
    fun dataStore(context: Context): DataStoreUtils = DataStoreUtils.getInstance(context.applicationContext)

    /** Non-blocking snapshot of the system prompt, falling back to [defaultSystemPrompt]. */
    fun systemPromptSnapshot(context: Context): String {
        val stored = dataStore(context).getString(KEY_SYSTEM_PROMPT)
        return if (stored.isNullOrBlank()) defaultSystemPrompt else stored
    }

    /** Suspending read awaiting DataStore hydration; returns [defaultSystemPrompt] when unset or blank. */
    suspend fun systemPromptAwait(context: Context): String {
        val stored = dataStore(context).getStringAwait(KEY_SYSTEM_PROMPT)
        return if (stored.isNullOrBlank()) defaultSystemPrompt else stored
    }

    /** Persists a custom [prompt]. */
    suspend fun setSystemPrompt(
        context: Context,
        prompt: String,
    ) {
        dataStore(context).setString(KEY_SYSTEM_PROMPT, prompt)
    }

    /** Restores the persisted system prompt to [defaultSystemPrompt]. */
    suspend fun resetSystemPrompt(context: Context) {
        dataStore(context).setString(KEY_SYSTEM_PROMPT, defaultSystemPrompt)
    }

    /** Removes obsolete SigLIP2 download tracking keys from older app versions. */
    suspend fun removeLegacySiglipKeys(
        context: Context,
        legacyFiles: List<String>,
    ) {
        dataStore(context).removeKeys(legacyFiles.map { "dlid_$it" } + "siglip_model_version")
    }
}
