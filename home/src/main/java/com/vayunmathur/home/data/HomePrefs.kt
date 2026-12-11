package com.vayunmathur.home.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.home.domain.AutomationRule
import com.vayunmathur.home.domain.AutomationRunResult
import com.vayunmathur.home.domain.HomeNetwork
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException

private const val TAG = "HomePrefs"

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
 * this device connected to, and it owns the phone-local automation state:
 * the designated home Wi-Fi networks, the automation rules, and the last
 * firing result per rule. Rules and networks live as JSON in this one store
 * (no second prefs file, no Room database for a handful of rows); corrupt or
 * unreadable prefs recover as empty defaults instead of crashing.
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

    /** Whether arrive/leave detection runs at all. Off keeps no callback registered. */
    val automationsEnabled: Flow<Boolean> = safeData().map { it[KEY_AUTOMATIONS_ENABLED] ?: false }

    suspend fun setAutomationsEnabled(enabled: Boolean) {
        store.edit { it[KEY_AUTOMATIONS_ENABLED] = enabled }
    }

    /** Wi-Fi networks the user designated as home (mesh + extender allowed). */
    val homeNetworks: Flow<List<HomeNetwork>> =
        safeData().map { prefs -> decodeList(prefs[KEY_HOME_NETWORKS], HomeNetwork.serializer()) }

    suspend fun setHomeNetworks(networks: List<HomeNetwork>) {
        store.edit { it[KEY_HOME_NETWORKS] = encodeList(networks, HomeNetwork.serializer()) }
    }

    /** All automation rules, enabled and disabled, in the user's order. */
    val automationRules: Flow<List<AutomationRule>> =
        safeData().map { prefs -> decodeList(prefs[KEY_AUTOMATION_RULES], AutomationRule.serializer()) }

    suspend fun setAutomationRules(rules: List<AutomationRule>) {
        store.edit { it[KEY_AUTOMATION_RULES] = encodeList(rules, AutomationRule.serializer()) }
    }

    suspend fun upsertRule(rule: AutomationRule) {
        store.edit { prefs ->
            val current = decodeList(prefs[KEY_AUTOMATION_RULES], AutomationRule.serializer())
            val next = current.filterNot { it.id == rule.id } + rule
            prefs[KEY_AUTOMATION_RULES] = encodeList(next, AutomationRule.serializer())
        }
    }

    suspend fun deleteRule(ruleId: String) {
        store.edit { prefs ->
            val current = decodeList(prefs[KEY_AUTOMATION_RULES], AutomationRule.serializer())
            prefs[KEY_AUTOMATION_RULES] = encodeList(current.filterNot { it.id == ruleId }, AutomationRule.serializer())
            val results = decodeList(prefs[KEY_AUTOMATION_RESULTS], AutomationRunResult.serializer())
            prefs[KEY_AUTOMATION_RESULTS] =
                encodeList(results.filterNot { it.ruleId == ruleId }, AutomationRunResult.serializer())
        }
    }

    /** Latest firing outcome per rule id, for the rules list. */
    val automationResults: Flow<List<AutomationRunResult>> =
        safeData().map { prefs -> decodeList(prefs[KEY_AUTOMATION_RESULTS], AutomationRunResult.serializer()) }

    suspend fun recordResult(result: AutomationRunResult) {
        store.edit { prefs ->
            val current = decodeList(prefs[KEY_AUTOMATION_RESULTS], AutomationRunResult.serializer())
            val next = (current.filterNot { it.ruleId == result.ruleId } + result).takeLast(MAX_RESULTS)
            prefs[KEY_AUTOMATION_RESULTS] = encodeList(next, AutomationRunResult.serializer())
        }
    }

    private fun safeData(): Flow<Preferences> =
        store.data.catch { error ->
            if (error is IOException) {
                Log.status(TAG, "could not read preferences, falling back to defaults", error)
                emit(emptyPreferences())
            } else {
                throw error
            }
        }

    /** Preferences keys and non-throwing JSON codecs. */
    internal companion object {
        private const val MIN_PORT = 1
        private const val MAX_PORT = 65_535
        private const val MAX_RESULTS = 50
        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        internal fun <T> decodeList(
            raw: String?,
            serializer: kotlinx.serialization.KSerializer<T>,
        ): List<T> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                json.decodeFromString(ListSerializer(serializer), raw)
            } catch (e: SerializationException) {
                Log.status(TAG, "corrupt persisted list, resetting to empty", e)
                emptyList()
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "invalid persisted list, resetting to empty", e)
                emptyList()
            }
        }

        private fun <T> encodeList(
            items: List<T>,
            serializer: kotlinx.serialization.KSerializer<T>,
        ): String = json.encodeToString(ListSerializer(serializer), items)

        private val KEY_LAST_HUB_ID = stringPreferencesKey("last_hub_id")
        private val KEY_LAST_HUB_NAME = stringPreferencesKey("last_hub_name")
        private val KEY_LAST_HUB_HOST = stringPreferencesKey("last_hub_host")
        private val KEY_LAST_HUB_PORT = stringPreferencesKey("last_hub_port")
        private val KEY_AUTOMATIONS_ENABLED = booleanPreferencesKey("automations_enabled")
        private val KEY_HOME_NETWORKS = stringPreferencesKey("home_networks_json")
        private val KEY_AUTOMATION_RULES = stringPreferencesKey("automation_rules_json")
        private val KEY_AUTOMATION_RESULTS = stringPreferencesKey("automation_results_json")
    }
}
