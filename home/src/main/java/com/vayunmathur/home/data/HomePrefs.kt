package com.vayunmathur.home.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.homeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "home_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** A hardware Matter hub this client connected to before (picker row + quick reconnect). */
data class RememberedHub(
    val hubId: String,
    val name: String,
    val host: String,
    val port: Int,
)

/**
 * The single preferences owner for :home.
 *
 * Only this class opens the app's DataStore. It remembers the last Matter hub
 * this device connected to so phones and TVs can reconnect cleanly without
 * rediscovering from scratch. Corrupt or unreadable prefs recover as empty
 * defaults instead of crashing.
 */
class HomePrefs(
    private val context: Context,
) {
    private val store get() = context.applicationContext.homeDataStore

    /** The last hub this client connected to, or null before the first join. */
    val lastHub: Flow<RememberedHub?> =
        safeData().map { prefs ->
            val id = prefs[KEY_LAST_HUB_ID]?.takeIf { it.isNotBlank() } ?: return@map null
            val host = prefs[KEY_LAST_HUB_HOST]?.takeIf { it.isNotBlank() } ?: return@map null
            val port =
                prefs[KEY_LAST_HUB_PORT]?.toIntOrNull()?.takeIf { it in MIN_PORT..MAX_PORT } ?: return@map null
            RememberedHub(id, prefs[KEY_LAST_HUB_NAME]?.takeIf { it.isNotBlank() } ?: id, host, port)
        }

    suspend fun rememberHub(hub: RememberedHub) {
        store.edit { prefs ->
            prefs[KEY_LAST_HUB_ID] = hub.hubId
            prefs[KEY_LAST_HUB_NAME] = hub.name
            prefs[KEY_LAST_HUB_HOST] = hub.host
            prefs[KEY_LAST_HUB_PORT] = hub.port.toString()
        }
    }

    private fun safeData(): Flow<Preferences> =
        store.data.catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }

    /** Constants for preference keys. */
    companion object {
        private const val MIN_PORT = 1
        private const val MAX_PORT = 65_535
        private val KEY_LAST_HUB_ID = stringPreferencesKey("last_hub_id")
        private val KEY_LAST_HUB_NAME = stringPreferencesKey("last_hub_name")
        private val KEY_LAST_HUB_HOST = stringPreferencesKey("last_hub_host")
        private val KEY_LAST_HUB_PORT = stringPreferencesKey("last_hub_port")
    }
}
