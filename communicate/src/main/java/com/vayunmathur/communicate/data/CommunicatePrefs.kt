package com.vayunmathur.communicate.data

import android.content.Context
import com.vayunmathur.communicate.domain.CallBlockingSettings
import com.vayunmathur.communicate.domain.canonicalNumber
import com.vayunmathur.communicate.domain.dialableNumberOrNull
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Single preferences owner for the Communicate app's call-blocking choices
 * (issue #955), over the shared [DataStoreUtils] backing store
 * (`datastore_default.preferences_pb`, whose corruption handler falls back
 * to empty preferences, i.e. both options off).
 */
class CommunicatePrefs private constructor(
    val dataStore: DataStoreUtils,
) {
    /** The current call-blocking choices, read synchronously from the mirrored snapshot. */
    fun callBlocking(): CallBlockingSettings {
        val hidden = dataStore.getBoolean(KEY_BLOCK_HIDDEN_NUMBERS, false)
        val unsaved = dataStore.getBoolean(KEY_BLOCK_UNSAVED_NUMBERS, false)
        return CallBlockingSettings(hidden, unsaved)
    }

    /** Suspend read of the call-blocking choices (safe before the mirror has hydrated). */
    suspend fun callBlockingAwait(): CallBlockingSettings {
        val hidden = dataStore.getBooleanAwait(KEY_BLOCK_HIDDEN_NUMBERS, false)
        val unsaved = dataStore.getBooleanAwait(KEY_BLOCK_UNSAVED_NUMBERS, false)
        return CallBlockingSettings(hidden, unsaved)
    }

    /** Reactive stream of the call-blocking choices. */
    fun callBlockingFlow(): Flow<CallBlockingSettings> {
        val hidden = dataStore.booleanFlow(KEY_BLOCK_HIDDEN_NUMBERS, false)
        val unsaved = dataStore.booleanFlow(KEY_BLOCK_UNSAVED_NUMBERS, false)
        return combine(hidden, unsaved) { h, u -> CallBlockingSettings(h, u) }
    }

    /** Persist the block-hidden-numbers choice. */
    suspend fun setBlockHiddenNumbers(block: Boolean) {
        dataStore.setBoolean(KEY_BLOCK_HIDDEN_NUMBERS, block)
    }

    /** Persist the block-unsaved-numbers choice. */
    suspend fun setBlockUnsavedNumbers(block: Boolean) {
        dataStore.setBoolean(KEY_BLOCK_UNSAVED_NUMBERS, block)
    }

    /**
     * The individually blocked numbers, in the form the user entered them.
     * Stored as one newline-joined string so the telephony hot path can
     * read the whole list synchronously from the mirrored snapshot.
     */
    fun blockedNumbers(): Set<String> {
        return parseBlockedNumbers(dataStore.getString(KEY_BLOCKED_NUMBERS))
    }

    /** Suspend read of the individually blocked numbers. */
    suspend fun blockedNumbersAwait(): Set<String> {
        return parseBlockedNumbers(dataStore.getStringAwait(KEY_BLOCKED_NUMBERS))
    }

    /** Reactive stream of the individually blocked numbers. */
    fun blockedNumbersFlow(): Flow<Set<String>> {
        return dataStore.stringFlow(KEY_BLOCKED_NUMBERS).map { parseBlockedNumbers(it) }
    }

    /**
     * Add [number] to the individual block list. Returns the dialable form
     * stored, or null when [number] is not a dialable phone number.
     */
    suspend fun addBlockedNumber(number: String): String? {
        val dialable = dialableNumberOrNull(number) ?: return null
        val current = blockedNumbersAwait()
        val canonical = canonicalNumber(dialable)
        if (current.any { canonicalNumber(it) == canonical }) {
            return dialable
        }
        dataStore.setString(KEY_BLOCKED_NUMBERS, (current + dialable).sorted().joinToString("\n"))
        return dialable
    }

    /** Remove [number] from the individual block list. */
    suspend fun removeBlockedNumber(number: String) {
        val canonical = canonicalNumber(number)
        val kept = blockedNumbersAwait().filterNot {
            canonicalNumber(it) == canonical
        }
        dataStore.setString(KEY_BLOCKED_NUMBERS, kept.sorted().joinToString("\n"))
    }

    /** Process-wide [CommunicatePrefs] factory and key constants. */
    companion object {
        const val KEY_BLOCK_HIDDEN_NUMBERS = "block_hidden_numbers"
        const val KEY_BLOCK_UNSAVED_NUMBERS = "block_unsaved_numbers"
        const val KEY_BLOCKED_NUMBERS = "blocked_numbers"

        /** Parse the newline-joined blocked-number list, dropping blank entries. */
        fun parseBlockedNumbers(raw: String?): Set<String> {
            return raw?.split("\n")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        }

        /** Obtain [CommunicatePrefs] for [context]. */
        fun get(context: Context): CommunicatePrefs {
            return CommunicatePrefs(DataStoreUtils.getInstance(context))
        }

        /** Wrap an explicit [DataStoreUtils] instance (used by screens and tests). */
        fun from(dataStore: DataStoreUtils): CommunicatePrefs {
            return CommunicatePrefs(dataStore)
        }
    }
}
