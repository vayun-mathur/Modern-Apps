package com.vayunmathur.remote.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import com.vayunmathur.remote.domain.InputMode
import com.vayunmathur.remote.domain.SavedTv
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException

private const val TAG = "RemotePrefs"

private val Context.remoteDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "remote_prefs",
    corruptionHandler =
        ReplaceFileCorruptionHandler { err ->
            Log.error(TAG, "remote_prefs corrupted; resetting to defaults", err)
            emptyPreferences()
        },
)

/** Snapshot of startup preferences read in one DataStore pass. */
data class RemoteStartupSnapshot(
    val savedTvs: List<SavedTv> = emptyList(),
    val lastDeviceId: String? = null,
    val inputMode: InputMode = InputMode.DPAD,
    val hardwareVolumeKeys: Boolean = true,
)

/** Persisted PKCS#8 private key and X.509 DER certificate encoded as Base64. */
data class StoredClientIdentity(
    val privateKeyBase64: String,
    val certBase64: String,
)

/**
 * Sole preferences owner for `:remote`.
 *
 * Persists paired Google TV records (including each TV's pinned SHA-256 certificate
 * fingerprint), UI preferences, and the device's persistent RSA-2048 client identity.
 * Recovers per-key from corrupted values with safe defaults.
 */
class RemotePrefs(
    context: Context,
) {
    private val dataStore = context.applicationContext.remoteDataStore

    private val safeData: Flow<Preferences> =
        dataStore.data.catch { err ->
            if (err is IOException || err is CorruptionException) {
                Log.error(TAG, "Failed reading remote_prefs; using defaults", err)
                emit(emptyPreferences())
            } else {
                throw err
            }
        }

    val savedTvs: Flow<List<SavedTv>> =
        safeData.map { prefs -> decodeSavedTvs(prefs[KEY_SAVED_TVS]) }

    val lastDeviceId: Flow<String?> =
        safeData.map { prefs -> prefs[KEY_LAST_DEVICE_ID]?.takeIf { it.isNotBlank() } }

    val inputMode: Flow<InputMode> =
        safeData.map { prefs -> decodeInputMode(prefs[KEY_INPUT_MODE]) }

    val hardwareVolumeKeys: Flow<Boolean> =
        safeData.map { prefs -> prefs[KEY_HW_VOLUME_KEYS] ?: true }

    suspend fun readStartupSnapshot(): RemoteStartupSnapshot {
        val prefs = safeData.first()
        return RemoteStartupSnapshot(
            savedTvs = decodeSavedTvs(prefs[KEY_SAVED_TVS]),
            lastDeviceId = prefs[KEY_LAST_DEVICE_ID]?.takeIf { it.isNotBlank() },
            inputMode = decodeInputMode(prefs[KEY_INPUT_MODE]),
            hardwareVolumeKeys = prefs[KEY_HW_VOLUME_KEYS] ?: true,
        )
    }

    suspend fun readClientIdentity(): StoredClientIdentity? {
        val prefs = safeData.first()
        val key = prefs[KEY_CLIENT_PRIVATE_KEY]?.takeIf { it.isNotBlank() } ?: return null
        val cert = prefs[KEY_CLIENT_CERT]?.takeIf { it.isNotBlank() } ?: return null
        return StoredClientIdentity(privateKeyBase64 = key, certBase64 = cert)
    }

    suspend fun saveClientIdentity(identity: StoredClientIdentity) {
        dataStore.edit { prefs ->
            prefs[KEY_CLIENT_PRIVATE_KEY] = identity.privateKeyBase64
            prefs[KEY_CLIENT_CERT] = identity.certBase64
        }
    }

    suspend fun upsertSavedTv(tv: SavedTv) {
        dataStore.edit { prefs ->
            val current = decodeSavedTvs(prefs[KEY_SAVED_TVS]).filterNot { it.id == tv.id }
            val updated = (listOf(tv) + current).sortedByDescending { it.lastConnectedAtMs }
            prefs[KEY_SAVED_TVS] = encodeSavedTvs(updated)
            prefs[KEY_LAST_DEVICE_ID] = tv.id
        }
    }

    suspend fun removeSavedTv(deviceId: String) {
        dataStore.edit { prefs ->
            val updated = decodeSavedTvs(prefs[KEY_SAVED_TVS]).filterNot { it.id == deviceId }
            prefs[KEY_SAVED_TVS] = encodeSavedTvs(updated)
            if (prefs[KEY_LAST_DEVICE_ID] == deviceId) {
                val next = updated.firstOrNull()?.id
                if (next != null) {
                    prefs[KEY_LAST_DEVICE_ID] = next
                } else {
                    prefs.remove(KEY_LAST_DEVICE_ID)
                }
            }
        }
    }

    suspend fun setLastDeviceId(deviceId: String?) {
        dataStore.edit { prefs ->
            if (deviceId.isNullOrBlank()) {
                prefs.remove(KEY_LAST_DEVICE_ID)
            } else {
                prefs[KEY_LAST_DEVICE_ID] = deviceId
            }
        }
    }

    suspend fun setInputMode(mode: InputMode) {
        dataStore.edit { prefs ->
            prefs[KEY_INPUT_MODE] = mode.name
        }
    }

    suspend fun setHardwareVolumeKeys(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_HW_VOLUME_KEYS] = enabled
        }
    }

    companion object {
        private val KEY_SAVED_TVS = stringPreferencesKey("saved_tvs_json")
        private val KEY_LAST_DEVICE_ID = stringPreferencesKey("last_device_id")
        private val KEY_INPUT_MODE = stringPreferencesKey("input_mode")
        private val KEY_HW_VOLUME_KEYS = booleanPreferencesKey("hardware_volume_keys")
        private val KEY_CLIENT_PRIVATE_KEY = stringPreferencesKey("client_private_key_b64")
        private val KEY_CLIENT_CERT = stringPreferencesKey("client_cert_b64")

        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        internal fun decodeSavedTvs(raw: String?): List<SavedTv> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                json.decodeFromString(ListSerializer(SavedTv.serializer()), raw)
            }.onFailure { err ->
                Log.error(TAG, "Corrupt saved_tvs_json; recovering with empty list", err)
            }.getOrDefault(emptyList())
        }

        internal fun encodeSavedTvs(list: List<SavedTv>): String =
            json.encodeToString(ListSerializer(SavedTv.serializer()), list)

        internal fun decodeInputMode(raw: String?): InputMode =
            InputMode.entries.firstOrNull { it.name == raw } ?: InputMode.DPAD
    }
}
