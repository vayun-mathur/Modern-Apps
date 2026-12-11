package com.vayunmathur.securemail.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Immutable snapshot of the SecureMail account state. */
data class MailSettings(
    val address: String = "",
    val publicArmor: String = "",
    val fingerprintHex: String = "",
    val lastSyncMillis: Long = 0L,
) {
    val isConfigured: Boolean get() = address.isNotBlank()
}

private const val MAIL_CONFIG_TAG = "MailConfig"

private val Context.mailDataStore by preferencesDataStore(
    name = "securemail_config",
    corruptionHandler = ReplaceFileCorruptionHandler { e ->
        Log.status(MAIL_CONFIG_TAG, "MailConfig DataStore corrupted; resetting to defaults", e)
        emptyPreferences()
    },
)

/**
 * DataStore-backed persistence for [MailSettings] (non-secret fields only).
 * Recovers from file corruption or I/O read failures with empty defaults
 * ([MailSettings]).
 *
 * The DataStore instance is process-wide (held on the application context):
 * a per-[Context] delegate would give the service and the activity SEPARATE
 * DataStore objects on the same file, and the service's copy caches the
 * pre-claim empty state forever ("claimed but offline"). All readers/writers
 * go through [sharedStore] so there is exactly one cache.
 */
class MailConfig(context: Context) {
    private val dataStore = store(context)
    val settings: Flow<MailSettings> = dataStore.data
        .catch { e ->
            if (e is IOException) {
                Log.status(MAIL_CONFIG_TAG, "MailConfig read failed; using defaults", e)
                emit(emptyPreferences())
            } else {
                throw e
            }
        }
        .map { p ->
            MailSettings(
                address = p[KEY_ADDRESS] ?: "",
                publicArmor = p[KEY_PUBLIC] ?: "",
                fingerprintHex = p[KEY_FINGERPRINT] ?: "",
                lastSyncMillis = p[KEY_LAST_SYNC] ?: 0L,
            )
        }

    suspend fun setIdentity(address: String, publicArmor: String, fingerprintHex: String) {
        dataStore.edit {
            it[KEY_ADDRESS] = address
            it[KEY_PUBLIC] = publicArmor
            it[KEY_FINGERPRINT] = fingerprintHex
        }
    }

    suspend fun setLastSync(epochMillis: Long) {
        dataStore.edit { it[KEY_LAST_SYNC] = epochMillis }
    }

    suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    /** Shared constants and helpers for MailConfig. */
    companion object {
        @Volatile
        private var sharedStore: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>? =
            null

        private fun store(
            app: Context,
        ): androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> =
            sharedStore ?: synchronized(this) {
                sharedStore ?: app.applicationContext.mailDataStore.also { sharedStore = it }
            }

        private val KEY_ADDRESS = stringPreferencesKey("address")
        private val KEY_PUBLIC = stringPreferencesKey("public_armor")
        private val KEY_FINGERPRINT = stringPreferencesKey("fingerprint_hex")
        private val KEY_LAST_SYNC = longPreferencesKey("last_sync")
    }
}
