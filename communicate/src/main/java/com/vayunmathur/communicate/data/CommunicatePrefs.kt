package com.vayunmathur.communicate.data

import android.content.Context
import com.vayunmathur.communicate.domain.CallBlockingSettings
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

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

    /** Process-wide [CommunicatePrefs] factory and key constants. */
    companion object {
        const val KEY_BLOCK_HIDDEN_NUMBERS = "block_hidden_numbers"
        const val KEY_BLOCK_UNSAVED_NUMBERS = "block_unsaved_numbers"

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
