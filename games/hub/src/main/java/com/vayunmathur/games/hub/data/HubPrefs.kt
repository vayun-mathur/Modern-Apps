package com.vayunmathur.games.hub.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.UUID

private const val TAG = "HubPrefs"
private const val STORE_NAME = "hub_controller"
private const val KEY_SENDER = "hub_sender_id"
private const val DEVICE_KEY_PREFIX = "hub_device_"

/**
 * Single DataStore owner for `games/hub`.
 *
 * Holds device-bound Play-on-TV controller identity and per-TV pairing keys in
 * `hub_controller.preferences_pb` (deliberately excluded from cloud/D2D backup
 * in `data_extraction_rules.xml` and `AppBackupAgent`). Recovers from file
 * corruption by resetting to empty preferences so a damaged file never crashes
 * the controller flow.
 */
private val Context.hubControllerStore by preferencesDataStore(
    name = STORE_NAME,
    corruptionHandler =
        ReplaceFileCorruptionHandler { e ->
            Log.error(TAG, "hub_controller DataStore corrupted; resetting to defaults", e)
            emptyPreferences()
        },
)

/** Preferences owner for Games Hub Play-on-TV controller identity and pairings. */
class HubPrefs(
    context: Context,
) {
    private val appContext = context.applicationContext

    /**
     * Returns this phone's persisted Play-on-TV sender id, generating and
     * storing a fresh UUID on first use. Never throws on storage I/O failure.
     */
    suspend fun getOrCreateSenderId(): String {
        val stored =
            readPrefsOrEmpty()[byteArrayPreferencesKey(KEY_SENDER)]
                ?.takeIf { it.isNotEmpty() }
                ?.toString(Charsets.UTF_8)
        if (stored != null) return stored
        val fresh = UUID.randomUUID().toString()
        try {
            appContext.hubControllerStore.edit {
                it[byteArrayPreferencesKey(KEY_SENDER)] = fresh.toByteArray(Charsets.UTF_8)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Failed to persist Play-on-TV sender id", e)
        }
        return fresh
    }

    /** Loads all persisted per-TV device keys keyed by host id. */
    suspend fun loadAllDeviceKeys(): Map<String, ByteArray> {
        val prefs = readPrefsOrEmpty()
        val result = HashMap<String, ByteArray>()
        for ((key, value) in prefs.asMap()) {
            if (key.name.startsWith(DEVICE_KEY_PREFIX) && value is ByteArray && value.isNotEmpty()) {
                result[key.name.removePrefix(DEVICE_KEY_PREFIX)] = value.copyOf()
            }
        }
        return result
    }

    /** Persists a non-empty device key for [hostId]. Rejects blank host ids or empty keys. */
    suspend fun saveDeviceKey(
        hostId: String,
        key: ByteArray,
    ) {
        if (hostId.isBlank() || key.isEmpty()) return
        try {
            appContext.hubControllerStore.edit {
                it[byteArrayPreferencesKey("$DEVICE_KEY_PREFIX$hostId")] = key.copyOf()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Failed to persist device key for $hostId", e)
        }
    }

    private suspend fun readPrefsOrEmpty(): Preferences =
        try {
            appContext.hubControllerStore.data.first()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Failed to read hub_controller preferences; using defaults", e)
            emptyPreferences()
        }
}
