package com.vayunmathur.appstore.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private val Context.settingsDataStore by preferencesDataStore(
    name = "appstore-settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * User-adjustable preferences for the store.
 *
 * The persisted value is mirrored into a [StateFlow] so the settings UI can render the
 * stored choice without a suspending read. The default is applied on read
 * ([DEFAULT_AUTO_INSTALL_UPDATES]) rather than written at first launch, so an existing user
 * with nothing stored still gets the documented default.
 */
class SettingsRepository(
    private val context: Context,
    scope: CoroutineScope,
) {
    private val _autoInstallUpdates = MutableStateFlow(DEFAULT_AUTO_INSTALL_UPDATES)
    private val _enabledSources = MutableStateFlow(AppSource.DEFAULT_ENABLED)

    /**
     * Whether the periodic update check may also download and install updates on its own,
     * with no tap. Third-party APKs are off by default: this installs third-party APKs
     * without the user present, so it is strictly opt-in. With it off the same updates
     * wait for the user to ask for them.
     * Either way the install itself is silent, so this only decides who starts it. Only
     * ever acts on updates that install silently (see the worker).
     */
    val autoInstallUpdates: StateFlow<Boolean> = _autoInstallUpdates.asStateFlow()

    /**
     * The sources the store may talk to. First-party sources ([AppSource.MODERN_APPS],
     * [AppSource.PROPRIETARY], [AppSource.WATCH_FACES]) are on for a fresh install;
     * [AppSource.FDROID], [AppSource.IZZY], and [AppSource.ACCRESCENT] start off until
     * the user opts in.
     *
     * What is persisted is the *disabled* set once the user edits anything;
     * until then the read returns [AppSource.DEFAULT_ENABLED].
     */
    val enabledSources: StateFlow<Set<AppSource>> = _enabledSources.asStateFlow()

    init {
        scope.launch {
            migrateUnifiedProprietaryIfNeeded()
            context.settingsDataStore.data
                .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
                .collect { prefs ->
                    _autoInstallUpdates.value = prefs.autoInstallUpdates()
                    _enabledSources.value = resolveEnabledSources(prefs)
                }
        }
    }

    /**
     * One-way migration unifying legacy `PROPRIETARY` + `PLAYSTORE` toggles into the
     * single [AppSource.PROPRIETARY] toggle: if EITHER was previously enabled (or a
     * legacy `play_store_enabled` boolean was true), the unified toggle migrates to ON.
     */
    suspend fun migrateUnifiedProprietaryIfNeeded() =
        withContext(Dispatchers.IO) {
            try {
                context.settingsDataStore.edit { prefs ->
                    migrateUnifiedProprietaryPrefs(prefs)
                }
            } catch (_: IOException) {
                // Read path applies the exact same pure resolution even before persistence succeeds.
            }
        }

    suspend fun setAutoInstallUpdates(enabled: Boolean) =
        withContext(Dispatchers.IO) {
            context.settingsDataStore.edit { it[KEY_AUTO_INSTALL_UPDATES] = enabled }
        }

    suspend fun setSourceEnabled(
        source: AppSource,
        enabled: Boolean,
    ) = withContext(Dispatchers.IO) {
        if (source !in AppSource.TOGGLEABLE) return@withContext
        context.settingsDataStore.edit { prefs ->
            // Complete any pending one-way migration first, then store the explicit
            // disabled complement so future edits stay unambiguous.
            val current = resolveEnabledSources(prefs)
            val next = if (enabled) current + source else current - source
            prefs[KEY_DISABLED_SOURCES] =
                AppSource.entries.map { it.name }.toSet() - next.map { it.name }.toSet()
            prefs.remove(KEY_LEGACY_PLAY_STORE_ENABLED)
            prefs[KEY_UNIFIED_PROPRIETARY_MIGRATED] = true
        }
    }

    /**
     * One-shot read of the persisted value, for callers with no long-lived scope to
     * collect a flow — the [UpdateCheckWorker] is cold-started by WorkManager and needs the
     * committed choice, not the not-yet-populated flow default.
     */
    suspend fun readAutoInstallUpdates(): Boolean = read().autoInstallUpdates()

    /** One-shot read of [enabledSources], applying the unified Proprietary migration if needed. */
    suspend fun readEnabledSources(): Set<AppSource> {
        migrateUnifiedProprietaryIfNeeded()
        return resolveEnabledSources(read())
    }

    private suspend fun read(): Preferences =
        context.settingsDataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()

    private fun Preferences.autoInstallUpdates(): Boolean =
        this[KEY_AUTO_INSTALL_UPDATES] ?: DEFAULT_AUTO_INSTALL_UPDATES

    /** Holds DataStore keys, migration helpers, and defaults for store settings. */
    companion object {
        const val DEFAULT_AUTO_INSTALL_UPDATES = false
        internal const val LEGACY_PLAYSTORE_SOURCE_NAME = "PLAYSTORE"

        internal val KEY_AUTO_INSTALL_UPDATES =
            booleanPreferencesKey("auto_install_updates")
        internal val KEY_DISABLED_SOURCES =
            stringSetPreferencesKey("disabled_sources")
        internal val KEY_LEGACY_PLAY_STORE_ENABLED =
            booleanPreferencesKey("play_store_enabled")
        internal val KEY_UNIFIED_PROPRIETARY_MIGRATED =
            booleanPreferencesKey("unified_proprietary_migrated")

        /**
         * Pure resolution of enabled [AppSource] values from raw [prefs], applying the
         * one-way `PROPRIETARY` + `PLAYSTORE` union before [KEY_UNIFIED_PROPRIETARY_MIGRATED]
         * is recorded.
         */
        internal fun resolveEnabledSources(prefs: Preferences): Set<AppSource> {
            val rawDisabled = prefs[KEY_DISABLED_SOURCES]
            val migrated = prefs[KEY_UNIFIED_PROPRIETARY_MIGRATED] == true
            if (rawDisabled == null) {
                return AppSource.DEFAULT_ENABLED
            }
            val disabled =
                rawDisabled
                    .mapNotNullTo(mutableSetOf()) { runCatching { AppSource.valueOf(it) }.getOrNull() }
            if (!migrated) {
                val oldProprietaryEnabled = AppSource.PROPRIETARY.name !in rawDisabled
                val oldPlayEnabled =
                    (LEGACY_PLAYSTORE_SOURCE_NAME !in rawDisabled) ||
                        (prefs[KEY_LEGACY_PLAY_STORE_ENABLED] == true)
                if (oldProprietaryEnabled || oldPlayEnabled) {
                    disabled.remove(AppSource.PROPRIETARY)
                } else {
                    disabled.add(AppSource.PROPRIETARY)
                }
            }
            return AppSource.entries.toSet() - disabled
        }

        /**
         * Persists the one-way migration in [prefs] if not yet migrated.
         * Returns true if [prefs] was modified.
         */
        internal fun migrateUnifiedProprietaryPrefs(prefs: MutablePreferences): Boolean {
            if (prefs[KEY_UNIFIED_PROPRIETARY_MIGRATED] == true) return false
            val rawDisabled = prefs[KEY_DISABLED_SOURCES]
            if (rawDisabled != null) {
                val oldProprietaryEnabled = AppSource.PROPRIETARY.name !in rawDisabled
                val oldPlayEnabled =
                    (LEGACY_PLAYSTORE_SOURCE_NAME !in rawDisabled) ||
                        (prefs[KEY_LEGACY_PLAY_STORE_ENABLED] == true)
                val nextDisabled =
                    rawDisabled
                        .filterNot { it == LEGACY_PLAYSTORE_SOURCE_NAME }
                        .toMutableSet()
                if (oldProprietaryEnabled || oldPlayEnabled) {
                    nextDisabled.remove(AppSource.PROPRIETARY.name)
                } else {
                    nextDisabled.add(AppSource.PROPRIETARY.name)
                }
                prefs[KEY_DISABLED_SOURCES] = nextDisabled
            }
            prefs.remove(KEY_LEGACY_PLAY_STORE_ENABLED)
            prefs[KEY_UNIFIED_PROPRIETARY_MIGRATED] = true
            return true
        }

        /**
         * Persisted `entry.json` index SHA-256 for [repoUrl], stored in the app's
         * single DataStore so unchanged F-Droid-format indexes can be skipped on
         * subsequent syncs without adding a Room schema migration.
         */
        suspend fun readRepoIndexSha256(
            context: Context,
            repoUrl: String,
        ): String? =
            withContext(Dispatchers.IO) {
                context.settingsDataStore.data
                    .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
                    .first()[repoIndexSha256Key(repoUrl)]
            }

        /** Persist the verified `entry.json` index SHA-256 for [repoUrl]. */
        suspend fun writeRepoIndexSha256(
            context: Context,
            repoUrl: String,
            sha256: String,
        ) {
            withContext(Dispatchers.IO) {
                context.settingsDataStore.edit { prefs ->
                    prefs[repoIndexSha256Key(repoUrl)] = sha256.lowercase()
                }
            }
        }

        private fun repoIndexSha256Key(repoUrl: String): Preferences.Key<String> =
            stringPreferencesKey("repo_index_sha256_${repoUrl.trimEnd('/')}")

        /** Test seam: direct edit access for seeding legacy pre-migration DataStore state. */
        internal suspend fun editForTest(
            context: Context,
            block: (MutablePreferences) -> Unit,
        ) = withContext(Dispatchers.IO) {
            context.settingsDataStore.edit { block(it) }
        }
    }
}
