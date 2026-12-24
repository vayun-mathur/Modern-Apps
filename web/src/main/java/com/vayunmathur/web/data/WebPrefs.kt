package com.vayunmathur.web.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import com.vayunmathur.web.domain.ShieldLevel
import com.vayunmathur.web.domain.ShieldsSettings
import com.vayunmathur.web.platform.BrowserTab
import com.vayunmathur.web.platform.CacheMode
import com.vayunmathur.web.platform.SearchEngine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val TAG = "WebPrefs"

/**
 * Snapshot of persisted browser preferences and saved tabs for one window.
 * Every field carries a safe default so corrupt or mismatched keys recover cleanly.
 */
data class WebPrefsSnapshot(
    val savedTabs: List<BrowserTab>,
    val activeTabId: String?,
    val cacheModeName: String?,
    val searchEngineName: String?,
    val jsEnabled: Boolean,
    val blockThirdPartyCookies: Boolean,
    val desktopMode: Boolean,
    val localNetworkDenied: Boolean,
    val searchBarAtBottom: Boolean,
    val shields: ShieldsSettings,
)

/** Persisted global browser and shields preferences payload for [WebPrefs.writeSettings]. */
data class WebSettingsPrefs(
    val cacheMode: CacheMode,
    val searchEngine: SearchEngine,
    val jsEnabled: Boolean,
    val blockThirdPartyCookies: Boolean,
    val desktopMode: Boolean,
    val searchBarAtBottom: Boolean,
    val shields: ShieldsSettings,
)

/**
 * Single preferences owner for `:web` (`web_prefs.xml`).
 *
 * All reads and writes to `web_prefs` flow through this object so type corruption
 * (`ClassCastException`) or malformed tab JSON recovers per key with documented defaults
 * instead of discarding unrelated settings or crashing startup.
 */
object WebPrefs {
    /** SharedPreferences file name (referenced by `AppBackupAgent` and `data_extraction_rules.xml`). */
    const val PREFS_NAME = "web_prefs"

    const val KEY_SAVED_TABS = "web_saved_tabs"
    const val KEY_ACTIVE_TAB = "web_active_tab_id"
    const val KEY_CACHE_MODE = "web_cache_mode"
    const val KEY_JS_ENABLED = "web_js_enabled"
    const val KEY_BLOCK_THIRD_PARTY = "web_block_third_party"
    const val KEY_DESKTOP_MODE = "web_desktop_mode"
    const val KEY_SEARCH_ENGINE = "web_search_engine"
    const val KEY_SHIELD_LEVEL = "web_shield_level"
    const val KEY_SHIELD_TRACKERS = "web_shield_trackers"
    const val KEY_SHIELD_COSMETIC = "web_shield_cosmetic"
    const val KEY_SHIELD_FINGERPRINT = "web_shield_fingerprint"
    const val KEY_SHIELD_HTTPS = "web_shield_https"
    const val KEY_LOCAL_NETWORK_DENIED = "web_local_network_denied"
    const val KEY_SEARCH_BAR_BOTTOM = "web_search_bar_bottom"
    const val KEY_WEBUSB_GRANTS = "web_webusb_grants"
    const val KEY_WEB_HARDWARE_GRANTS = "web_hardware_grants"

    private const val SAVED_TABS_PREFIX = "${KEY_SAVED_TABS}_"
    private const val ACTIVE_TAB_PREFIX = "${KEY_ACTIVE_TAB}_"

    private val json = Json { ignoreUnknownKeys = true }

    private fun open(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Reads one string pref, returning [default] if missing or stored under a corrupt type. */
    private fun SharedPreferences.safeString(
        key: String,
        default: String? = null,
    ): String? =
        runCatching { getString(key, default) }.getOrElse { e ->
            Log.status(TAG, "corrupt string pref '$key', using default", e)
            default
        }

    /** Reads one boolean pref, returning [default] if missing or stored under a corrupt type. */
    private fun SharedPreferences.safeBoolean(
        key: String,
        default: Boolean,
    ): Boolean =
        runCatching { getBoolean(key, default) }.getOrElse { e ->
            Log.status(TAG, "corrupt boolean pref '$key', using default", e)
            default
        }

    /** Decodes a serialized tab list without throwing; returns emptyList on corrupt JSON. */
    fun decodeSavedTabs(raw: String?): List<BrowserTab> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<BrowserTab>>(raw) }.getOrElse { e ->
            Log.status(TAG, "corrupt saved tabs JSON, falling back to empty", e)
            emptyList()
        }
    }

    /** Reads the full persisted snapshot for a window; never throws on corrupt entries. */
    fun readSnapshot(
        context: Context,
        savedTabsKey: String,
        activeTabKey: String,
        incognito: Boolean,
    ): WebPrefsSnapshot {
        val sp = open(context)
        val defaults = ShieldsSettings.AGGRESSIVE_DEFAULTS
        val rawTabs = if (incognito) null else sp.safeString(savedTabsKey)
        val levelName = sp.safeString(KEY_SHIELD_LEVEL)
        return WebPrefsSnapshot(
            savedTabs = decodeSavedTabs(rawTabs),
            activeTabId = if (incognito) null else sp.safeString(activeTabKey),
            cacheModeName = sp.safeString(KEY_CACHE_MODE),
            searchEngineName = sp.safeString(KEY_SEARCH_ENGINE),
            jsEnabled = sp.safeBoolean(KEY_JS_ENABLED, true),
            blockThirdPartyCookies = sp.safeBoolean(KEY_BLOCK_THIRD_PARTY, false),
            desktopMode = sp.safeBoolean(KEY_DESKTOP_MODE, false),
            localNetworkDenied = sp.safeBoolean(KEY_LOCAL_NETWORK_DENIED, false),
            searchBarAtBottom = sp.safeBoolean(KEY_SEARCH_BAR_BOTTOM, true),
            shields =
                ShieldsSettings(
                    level =
                        levelName?.let { runCatching { ShieldLevel.valueOf(it) }.getOrNull() }
                            ?: defaults.level,
                    blockTrackers = sp.safeBoolean(KEY_SHIELD_TRACKERS, true),
                    cosmeticFiltering = sp.safeBoolean(KEY_SHIELD_COSMETIC, true),
                    fingerprintProtection = sp.safeBoolean(KEY_SHIELD_FINGERPRINT, true),
                    httpsUpgrade = sp.safeBoolean(KEY_SHIELD_HTTPS, true),
                ),
        )
    }

    /** Whether third-party cookies are blocked globally. */
    fun blockThirdPartyCookies(context: Context): Boolean = open(context).safeBoolean(KEY_BLOCK_THIRD_PARTY, false)

    /** Whether a saved-tabs entry already exists for [savedTabsKey]. */
    fun hasSavedTabs(
        context: Context,
        savedTabsKey: String,
    ): Boolean = runCatching { open(context).contains(savedTabsKey) }.getOrDefault(false)

    /** Persists a window's tab list and active tab id. */
    fun writeTabs(
        context: Context,
        savedTabsKey: String,
        activeTabKey: String,
        tabs: List<BrowserTab>,
        activeTabId: String?,
    ) {
        open(context).edit {
            putString(savedTabsKey, json.encodeToString(tabs))
            putString(activeTabKey, activeTabId)
        }
    }

    /** Persists global browser and shields preferences. */
    fun writeSettings(
        context: Context,
        settings: WebSettingsPrefs,
    ) {
        open(context).edit {
            putString(KEY_CACHE_MODE, settings.cacheMode.name)
            putString(KEY_SEARCH_ENGINE, settings.searchEngine.name)
            putBoolean(KEY_JS_ENABLED, settings.jsEnabled)
            putBoolean(KEY_BLOCK_THIRD_PARTY, settings.blockThirdPartyCookies)
            putBoolean(KEY_DESKTOP_MODE, settings.desktopMode)
            putBoolean(KEY_SEARCH_BAR_BOTTOM, settings.searchBarAtBottom)
            putString(KEY_SHIELD_LEVEL, settings.shields.level?.name)
            putBoolean(KEY_SHIELD_TRACKERS, settings.shields.blockTrackers != false)
            putBoolean(KEY_SHIELD_COSMETIC, settings.shields.cosmeticFiltering != false)
            putBoolean(KEY_SHIELD_FINGERPRINT, settings.shields.fingerprintProtection != false)
            putBoolean(KEY_SHIELD_HTTPS, settings.shields.httpsUpgrade != false)
        }
    }

    /** Records that the user denied the local-network permission prompt. */
    fun writeLocalNetworkDenied(
        context: Context,
        denied: Boolean,
    ) {
        open(context).edit { putBoolean(KEY_LOCAL_NETWORK_DENIED, denied) }
    }

    /** Reads persisted per-origin WebUSB device grants; recovers cleanly to empty on corrupt JSON. */
    fun readWebUsbGrants(context: Context): Map<String, Set<String>> {
        val raw = open(context).safeString(KEY_WEBUSB_GRANTS) ?: return emptyMap()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, List<String>>>(raw)
                .mapValues { (_, keys) -> keys.toSet() }
        }.getOrElse { e ->
            Log.status(TAG, "corrupt WebUSB grants JSON, falling back to empty", e)
            emptyMap()
        }
    }

    /** Persists per-origin WebUSB device grants (`origin -> set of device keys`). */
    fun writeWebUsbGrants(
        context: Context,
        grants: Map<String, Set<String>>,
    ) {
        val encoded = json.encodeToString(grants.mapValues { (_, keys) -> keys.sorted() })
        open(context).edit { putString(KEY_WEBUSB_GRANTS, encoded) }
    }

    /**
     * Reads persisted per-namespace hardware API grants (`namespace -> origin -> set of keys`);
     * recovers cleanly to empty on corrupt JSON.
     */
    fun readWebHardwareGrants(context: Context): Map<String, Map<String, Set<String>>> {
        val raw = open(context).safeString(KEY_WEB_HARDWARE_GRANTS) ?: return emptyMap()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, Map<String, List<String>>>>(raw)
                .mapValues { (_, byOrigin) -> byOrigin.mapValues { (_, keys) -> keys.toSet() } }
        }.getOrElse { e ->
            Log.status(TAG, "corrupt Web hardware grants JSON, falling back to empty", e)
            emptyMap()
        }
    }

    /** Persists per-namespace hardware API grants (`namespace -> origin -> set of keys`). */
    fun writeWebHardwareGrants(
        context: Context,
        grants: Map<String, Map<String, Set<String>>>,
    ) {
        val encoded = json.encodeToString(
            grants.mapValues { (_, byOrigin) -> byOrigin.mapValues { (_, keys) -> keys.sorted() } },
        )
        open(context).edit { putString(KEY_WEB_HARDWARE_GRANTS, encoded) }
    }

    /**
     * Removes persisted tab-sets for closed secondary windows and returns every tab id
     * still referenced by surviving windows so unreachable thumbnails can be reaped.
     */
    fun pruneClosedWindows(
        context: Context,
        liveWindowIds: Set<String>,
    ): Set<String> {
        val sp = open(context)
        val editor = sp.edit()
        val removedKeys = mutableSetOf<String>()
        for (key in sp.all.keys) {
            val windowId =
                when {
                    key.startsWith(SAVED_TABS_PREFIX) -> key.removePrefix(SAVED_TABS_PREFIX)
                    key.startsWith(ACTIVE_TAB_PREFIX) -> key.removePrefix(ACTIVE_TAB_PREFIX)
                    else -> null
                } ?: continue
            if (windowId !in liveWindowIds) {
                editor.remove(key)
                removedKeys.add(key)
            }
        }
        if (removedKeys.isNotEmpty()) editor.apply()

        return sp.all
            .filterKeys { it == KEY_SAVED_TABS || it.startsWith(SAVED_TABS_PREFIX) }
            .filterKeys { it !in removedKeys }
            .values
            .filterIsInstance<String>()
            .flatMap { saved -> decodeSavedTabs(saved).map { it.id } }
            .toSet()
    }
}
