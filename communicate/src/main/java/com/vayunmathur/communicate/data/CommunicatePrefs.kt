package com.vayunmathur.communicate.data

import android.content.Context
import com.vayunmathur.communicate.domain.CallBlockingMode
import com.vayunmathur.communicate.domain.canonicalNumber
import com.vayunmathur.communicate.domain.dialableNumberOrNull
import com.vayunmathur.communicate.service.CallBlockingTileService
import com.vayunmathur.library.util.DataStoreSnapshot
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * Single preferences owner for Communicate's settings (call-blocking settings and the remembered
 * dialer line selection) over the shared [DataStoreUtils] backing store
 * (`datastore_default.preferences_pb`, whose corruption handler falls back to empty preferences,
 * i.e. blocking off and no persisted dialer line).
 */
class CommunicatePrefs private constructor(
    val dataStore: DataStoreUtils,
    private val appContext: Context? = null,
) {
    /**
     * The active call-blocking mode, read synchronously from the mirrored snapshot.
     * Seamlessly migrates from the legacy boolean preferences if `call_blocking_mode`
     * has not been persisted yet.
     */
    fun callBlockingMode(): CallBlockingMode {
        val persisted = CallBlockingMode.fromPersisted(dataStore.getString(KEY_CALL_BLOCKING_MODE))
        if (persisted != null) return persisted
        return CallBlockingMode.fromLegacy(
            blockUnknown = dataStore.getBoolean(KEY_BLOCK_UNSAVED_NUMBERS, false),
            blockHidden = dataStore.getBoolean(KEY_BLOCK_HIDDEN_NUMBERS, false),
        )
    }

    /** Suspend read of the call-blocking mode (safe before the mirror has hydrated). */
    suspend fun callBlockingModeAwait(): CallBlockingMode {
        return resolveMode(dataStore.snapshot())
    }

    /** Reactive stream of the call-blocking mode, including legacy migration fallback. */
    fun callBlockingModeFlow(): Flow<CallBlockingMode> {
        val modeRaw = dataStore
            .stringFlow(KEY_CALL_BLOCKING_MODE)
            .onStart { emit(dataStore.getStringAwait(KEY_CALL_BLOCKING_MODE).orEmpty()) }
        val hidden = dataStore.booleanFlow(KEY_BLOCK_HIDDEN_NUMBERS, false)
        val unsaved = dataStore.booleanFlow(KEY_BLOCK_UNSAVED_NUMBERS, false)
        return combine(modeRaw, hidden, unsaved) { raw, h, u ->
            CallBlockingMode.fromPersisted(raw)
                ?: CallBlockingMode.fromLegacy(blockUnknown = u, blockHidden = h)
        }.distinctUntilChanged()
    }

    /**
     * The last active (non-OFF) call-blocking mode remembered for Quick Settings tile
     * toggling, defaulting to [CallBlockingMode.BLOCK_NON_CONTACTS].
     */
    fun lastActiveCallBlockingMode(): CallBlockingMode {
        val stored = CallBlockingMode.fromPersisted(dataStore.getString(KEY_LAST_ACTIVE_CALL_BLOCKING_MODE))
        if (stored != null && stored.isActive) return stored
        val current = callBlockingMode()
        return if (current.isActive) current else CallBlockingMode.BLOCK_NON_CONTACTS
    }

    /** Suspend read of the last active call-blocking mode. */
    suspend fun lastActiveCallBlockingModeAwait(): CallBlockingMode {
        val snap = dataStore.snapshot()
        val stored = CallBlockingMode.fromPersisted(snap.getString(KEY_LAST_ACTIVE_CALL_BLOCKING_MODE))
        if (stored != null && stored.isActive) return stored
        val current = resolveMode(snap)
        return if (current.isActive) current else CallBlockingMode.BLOCK_NON_CONTACTS
    }

    /**
     * Persist [mode], remembering the active mode as `last_active_call_blocking_mode`,
     * and request a Quick Settings tile refresh.
     */
    suspend fun setCallBlockingMode(mode: CallBlockingMode) {
        val previous = callBlockingModeAwait()
        if (mode.isActive) {
            dataStore.setString(KEY_LAST_ACTIVE_CALL_BLOCKING_MODE, mode.name)
        } else if (previous.isActive) {
            dataStore.setString(KEY_LAST_ACTIVE_CALL_BLOCKING_MODE, previous.name)
        }
        dataStore.setString(KEY_CALL_BLOCKING_MODE, mode.name)
        notifyTileChanged()
    }

    /**
     * Toggle call blocking via [CallBlockingMode.toggle] (used by the Quick Settings tile),
     * persist both the new mode and `last_active_call_blocking_mode`, and return the new mode.
     */
    suspend fun toggleCallBlockingMode(): CallBlockingMode {
        val current = callBlockingModeAwait()
        val lastActive = lastActiveCallBlockingModeAwait()
        val (nextMode, nextLastActive) = CallBlockingMode.toggle(current, lastActive)
        if (nextLastActive.isActive) {
            dataStore.setString(KEY_LAST_ACTIVE_CALL_BLOCKING_MODE, nextLastActive.name)
        }
        dataStore.setString(KEY_CALL_BLOCKING_MODE, nextMode.name)
        notifyTileChanged()
        return nextMode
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

    /** Synchronously read the last selected dialer line key from the mirrored snapshot, or null if unset. */
    fun dialerSelectedLineKey(): String? =
        dataStore.getString(KEY_DIALER_SELECTED_LINE)?.trim()?.takeIf { it.isNotEmpty() }

    /** Suspend read of the persisted dialer line key (awaits DataStore hydration). */
    suspend fun dialerSelectedLineKeyAwait(): String? =
        dataStore.getStringAwait(KEY_DIALER_SELECTED_LINE)?.trim()?.takeIf { it.isNotEmpty() }

    /** Reactive stream of the persisted dialer line key (null when unset or cleared). */
    fun dialerSelectedLineKeyFlow(): Flow<String?> =
        dataStore
            .stringFlow(KEY_DIALER_SELECTED_LINE)
            .map<String, String?> { it.trim().takeIf { value -> value.isNotEmpty() } }
            .onStart { emit(dialerSelectedLineKeyAwait()) }
            .distinctUntilChanged()

    /** Persist the selected dialer line key, or clear it when [lineKey] is null or blank. */
    suspend fun setDialerSelectedLineKey(lineKey: String?) {
        dataStore.setString(KEY_DIALER_SELECTED_LINE, lineKey?.trim().orEmpty())
    }

    private fun resolveMode(snapshot: DataStoreSnapshot): CallBlockingMode {
        val persisted = CallBlockingMode.fromPersisted(snapshot.getString(KEY_CALL_BLOCKING_MODE))
        if (persisted != null) return persisted
        return CallBlockingMode.fromLegacy(
            blockUnknown = snapshot.getBoolean(KEY_BLOCK_UNSAVED_NUMBERS, false),
            blockHidden = snapshot.getBoolean(KEY_BLOCK_HIDDEN_NUMBERS, false),
        )
    }

    private fun notifyTileChanged() {
        val ctx = appContext ?: return
        CallBlockingTileService.requestRefresh(ctx)
    }

    /** Process-wide [CommunicatePrefs] factory and key constants. */
    companion object {
        const val KEY_CALL_BLOCKING_MODE = "call_blocking_mode"
        const val KEY_LAST_ACTIVE_CALL_BLOCKING_MODE = "last_active_call_blocking_mode"
        const val KEY_BLOCK_HIDDEN_NUMBERS = "block_hidden_numbers"
        const val KEY_BLOCK_UNSAVED_NUMBERS = "block_unsaved_numbers"
        const val KEY_BLOCKED_NUMBERS = "blocked_numbers"
        const val KEY_DIALER_SELECTED_LINE = "dialer_selected_line"

        /** Parse the newline-joined blocked-number list, dropping blank entries. */
        fun parseBlockedNumbers(raw: String?): Set<String> {
            return raw?.split("\n")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        }

        /** Obtain [CommunicatePrefs] for [context]. */
        fun get(context: Context): CommunicatePrefs {
            val app = context.applicationContext
            return CommunicatePrefs(DataStoreUtils.getInstance(app), app)
        }

        /** Wrap an explicit [DataStoreUtils] instance (used by screens and tests). */
        fun from(
            dataStore: DataStoreUtils,
            context: Context? = null,
        ): CommunicatePrefs {
            return CommunicatePrefs(dataStore, context?.applicationContext)
        }
    }
}
