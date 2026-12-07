package com.vayunmathur.home.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.homeDataStore: DataStore<Preferences> by preferencesDataStore(name = "home_prefs")

/** A hub the phone has connected to before (picker row + auto-reconnect). */
data class RememberedHub(
    val hubId: String,
    val name: String,
    val host: String,
    val port: Int,
)

/**
 * The single preferences owner for :home.
 *
 * Only this class opens the app's DataStore. It remembers the last hub a
 * phone connected to (so reopening the app can offer it first) and the
 * hub's own friendly name and id on a TV. Corrupt or unreadable prefs read
 * as the documented defaults (no remembered hub, default hub name) instead
 * of crashing.
 */
class HomePrefs(
    private val context: Context,
) {
    private val store get() = context.applicationContext.homeDataStore

    /** The last hub this phone connected to, or null before the first join. */
    val lastHub: Flow<RememberedHub?> =
        safeData().map { prefs ->
            val id = prefs[KEY_LAST_HUB_ID] ?: return@map null
            val host = prefs[KEY_LAST_HUB_HOST] ?: return@map null
            val port = prefs[KEY_LAST_HUB_PORT]?.toIntOrNull() ?: return@map null
            RememberedHub(id, prefs[KEY_LAST_HUB_NAME] ?: id, host, port)
        }

    /** This device's hub id when it acts as a TV hub ("" until created). */
    val hubId: Flow<String> = safeData().map { it[KEY_HUB_ID] ?: "" }

    /** This device's hub friendly name when it acts as a TV hub. */
    val hubName: Flow<String> = safeData().map { it[KEY_HUB_NAME] ?: DEFAULT_HUB_NAME }

    suspend fun rememberHub(hub: RememberedHub) {
        store.edit { prefs ->
            prefs[KEY_LAST_HUB_ID] = hub.hubId
            prefs[KEY_LAST_HUB_NAME] = hub.name
            prefs[KEY_LAST_HUB_HOST] = hub.host
            prefs[KEY_LAST_HUB_PORT] = hub.port.toString()
        }
    }

    suspend fun setHubIdentity(
        hubId: String,
        hubName: String,
    ) {
        store.edit { prefs ->
            prefs[KEY_HUB_ID] = hubId
            prefs[KEY_HUB_NAME] = hubName
        }
    }

    private fun safeData(): Flow<Preferences> =
        store.data.catch { error ->
            if (error is IOException) {
                emit(
                    androidx.datastore.preferences.core
                        .emptyPreferences(),
                )
            } else {
                throw error
            }
        }

    /** Constants and factories for this type. */
    companion object {
        const val DEFAULT_HUB_NAME: String = "TV Hub"

        private val KEY_LAST_HUB_ID = stringPreferencesKey("last_hub_id")
        private val KEY_LAST_HUB_NAME = stringPreferencesKey("last_hub_name")
        private val KEY_LAST_HUB_HOST = stringPreferencesKey("last_hub_host")
        private val KEY_LAST_HUB_PORT = stringPreferencesKey("last_hub_port")
        private val KEY_HUB_ID = stringPreferencesKey("hub_id")
        private val KEY_HUB_NAME = stringPreferencesKey("hub_name")
    }
}
