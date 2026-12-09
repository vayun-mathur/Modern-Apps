package com.vayunmathur.uniflix.platform

import android.app.Application
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.data.AddonPrefs
import com.vayunmathur.uniflix.data.AddonStreamProvider
import com.vayunmathur.uniflix.data.JsStreamProvider
import com.vayunmathur.uniflix.data.NetworkClientBridge
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.ManifestError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.Instant

private val configJsonFormat = Json { ignoreUnknownKeys = true }

private const val MAX_CONFIG_ENTRIES = 64
private const val MAX_CONFIG_KEY_CHARS = 128
private const val MAX_CONFIG_VALUE_CHARS = 262_144
private const val MAX_CONFIG_JSON_CHARS = 524_288

/** Keys a plugin-supplied config merge must never write (JS prototype-pollution names). */
private val FORBIDDEN_CONFIG_KEYS = setOf("__proto__", "__definegetter__", "__definesetter__", "constructor", "prototype")

/** True when a plugin-supplied config entry is safe to persist. */
internal fun isPersistableConfigEntry(key: String, value: String): Boolean =
    key.isNotBlank() && key.length <= MAX_CONFIG_KEY_CHARS &&
        key.lowercase() !in FORBIDDEN_CONFIG_KEYS &&
        key.none { it.code < 0x20 || it.code == 0x7F } &&
        value.length <= MAX_CONFIG_VALUE_CHARS && value.none { it.code == 0 }

/** Merges [updates] into config JSON. Blank keys drop; a blank *value* deletes its key instead of storing
 * `""` — plugins emit `""` to clear (revoked tokens, `saveSession` padding), and every reader treats `""`
 * as absent (`configKeys` keeps only non-blank values, JS reads fields as falsy, UI maps missing to `""`). */
internal fun mergeConfigJson(configJson: String, updates: Map<String, String>): String {
    val base = runCatching {
        configJsonFormat.parseToJsonElement(configJson).jsonObject
    }.getOrDefault(JsonObject(emptyMap()))
    val merged = base.toMutableMap()
    for ((key, value) in updates) {
        if (!isPersistableConfigEntry(key, value)) continue
        if (value.isBlank()) {
            merged.remove(key)
            continue
        }
        if (key !in merged && merged.size >= MAX_CONFIG_ENTRIES) continue
        merged[key] = JsonPrimitive(value)
        if (JsonObject(merged).toString().length > MAX_CONFIG_JSON_CHARS) merged.remove(key)
    }
    return JsonObject(merged).toString()
}

/** Serialized best-effort persistence for plugin session saves (`__usaveconfig` / resolve `session`).
 * [save] only enqueues (the JS callback is synchronous); the read-merge-write runs under a per-addon mutex
 * against the *current* stored config, and a save for a deleted addon drops instead of resurrecting its row.
 * Ordering/epoch: [mergeNow] enqueues on the same queue as [save] and awaits, so execution order matches
 * enqueue order — queued mid-call saves run before a sign-in's final merge, never after it. [save] captures
 * the sign-out epoch at enqueue and drops if [signOutNow] bumped it before execution; [mergeNow] is not
 * epoch-filtered, so a sign-in merging after a sign-out during its flight still lands (it postdates it). */
internal class AddonConfigSaver(
    private val dbId: Long,
    private val loadConfig: suspend () -> String?,
    private val saveConfig: suspend (String) -> Unit,
    private val scope: CoroutineScope = sharedScope,
) {
    /** Enqueues a merge; never throws into the JS call that reported the save. */
    fun save(updates: Map<String, String>) {
        val filtered = withoutArkoseKeys(updates.filterKeys { it.isNotBlank() })
        if (filtered.isEmpty()) return
        val epoch = epochFor(dbId).get()
        scope.launch { runCatching { mergeLocked(filtered, epoch) } }
    }

    /** Bumps the epoch, then enqueues removal of [keys] behind queued saves and awaits it; an executing
     * save finishes first, then loses its session keys. Credentials/options kept; gone addon drops. */
    suspend fun signOutNow(keys: Set<String>) {
        epochFor(dbId).incrementAndGet()
        if (keys.isEmpty()) return
        scope.async {
            mutexFor(dbId).withLock {
                val current = loadConfig() ?: return@withLock
                saveConfig(removeConfigKeys(current, keys))
            }
        }.await()
    }

    /** Final merge queued behind prior [save]s (see class doc); drops when the addon is gone. */
    suspend fun mergeNow(updates: Map<String, String>) {
        val filtered = withoutArkoseKeys(updates.filterKeys { it.isNotBlank() })
        if (filtered.isEmpty()) return
        scope.async { mergeLocked(filtered) }.await()
    }

    /** Write primitive: one read-merge-write under the mutex; epoch-stale queued saves drop. */
    private suspend fun mergeLocked(updates: Map<String, String>, capturedEpoch: Long? = null) {
        mutexFor(dbId).withLock {
            if (capturedEpoch != null && capturedEpoch != epochFor(dbId).get()) return
            val current = loadConfig() ?: return
            saveConfig(mergeConfigJson(current, updates))
        }
    }

    /** Shared constants and helpers for AddonConfigSaver. */
    companion object {
        private val mutexes = java.util.concurrent.ConcurrentHashMap<Long, Mutex>()
        private val epochs = java.util.concurrent.ConcurrentHashMap<Long, java.util.concurrent.atomic.AtomicLong>()
        private val sharedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        private fun mutexFor(dbId: Long): Mutex = mutexes.computeIfAbsent(dbId) { Mutex() }

        private fun epochFor(dbId: Long) = epochs.computeIfAbsent(dbId) { java.util.concurrent.atomic.AtomicLong() }
    }
}

/** Builds the repository-backed [AddonConfigSaver] for one installed addon. */
internal fun addonConfigSaver(repository: UniflixRepository, dbId: Long): AddonConfigSaver =
    AddonConfigSaver(
        dbId = dbId,
        loadConfig = { repository.addonById(dbId)?.configJson },
        saveConfig = { merged -> repository.setAddonConfig(dbId, merged) },
    )

/** Reads one string field from a config JSON object string, or null. */
internal fun configString(configJson: String, key: String): String? =
    runCatching {
        configJsonFormat.parseToJsonElement(configJson).jsonObject[key]
            ?.let { (it as? JsonPrimitive)?.content }
    }.getOrNull()

/** Returns [configJson] with [keys] removed; other keys (credentials, options) are kept. */
internal fun removeConfigKeys(configJson: String, keys: Set<String>): String {
    val base = runCatching {
        configJsonFormat.parseToJsonElement(configJson).jsonObject
    }.getOrDefault(JsonObject(emptyMap()))
    return JsonObject(base.filterKeys { it !in keys }).toString()
}

/**
 * The plugin's own error text for the UI/badge, verbatim except [secrets]
 * redacted and a 280-char cap. JS plugins deliberately surface the server's
 * reply (status + body excerpt); mapping that through `friendlyError` would
 * replace it with a generic string and hide why sign-in failed, so JS-addon
 * failures use this instead. URL-addon failures keep `friendlyError`.
 */
internal fun pluginErrorText(
    error: Throwable?,
    vararg secrets: String,
    fallback: String = "The addon failed without an error message.",
): String {
    var text = error?.message?.trim().orEmpty()
    if (text.isBlank()) text = fallback
    // Longest first so a short secret cannot partially unmask a longer one.
    for (secret in secrets.filter { it.isNotBlank() }.sortedByDescending { it.length }) {
        text = text.replace(secret, "•••")
    }
    return if (text.length > 280) text.take(277).trimEnd() + "…" else text
}

/**
 * Session-secret values stored in [configJson] that a server reply could
 * quote back into an error message (cookie values, access/refresh/master
 * tokens, assertions, HMAC keys, API keys, passwords). [pluginErrorText]
 * callers pass these alongside any freshly typed credentials so a quoted
 * token never persists in `lastError` or a log line. Values under 4 chars
 * are skipped: they would redact common substrings, not secrets. Keys are
 * the session-key set plus any key whose name marks it secret-bearing, so
 * plugin-specific session keys (e.g. Max's `anonToken`) are covered too.
 */
internal fun configSecretValues(configJson: String): List<String> = runCatching {
    configJsonFormat.parseToJsonElement(configJson).jsonObject.entries.mapNotNull { (key, value) ->
        val text = (value as? JsonPrimitive)?.content ?: return@mapNotNull null
        val lower = key.lowercase()
        val secretKey = key in ADDON_SESSION_KEYS || key == "password" ||
            listOf("token", "cookie", "password", "secret", "assertion", "hmac", "apikey", "api_key", "session")
                .any { it in lower }
        if (secretKey && text.length >= 4) text else null
    }
}.getOrDefault(emptyList())

/** Every string value stored in [configJson], for export-time redaction. */
internal fun configAllValues(configJson: String): List<String> = runCatching {
    configJsonFormat.parseToJsonElement(configJson).jsonObject.values
        .mapNotNull { (it as? JsonPrimitive)?.content }
        .filter { it.length >= 4 }
}.getOrDefault(emptyList())

/**
 * Redacted diagnostic block for one addon, safe to paste into a bug report.
 *
 * Contains only: plugin id and version (for a JS plugin, re-read from the
 * `jsSource` header so a stale stored version cannot mislead), whether the
 * addon is signed in (a boolean — never which session key, and never any
 * config key or value), the stored [AddonEntity.lastError], the UniFlix app
 * version, the device model and Android version, and [timestampIso].
 *
 * The stored error was already redacted by [pluginErrorText] when it was
 * written; it is redacted again here with every stored config value (not
 * only the known secret keys) as defence in depth, so a server reply that
 * quoted a credential, cookie, token or any other config value back into
 * the error text cannot leak through the export either. The username is
 * redacted the same way. No username, password, cookie, token, config JSON
 * or catalog (TMDB) data is ever included.
 */
internal fun buildAddonDiagnostics(
    entity: AddonEntity,
    appVersion: String,
    deviceModel: String,
    androidRelease: String,
    androidSdk: Int,
    timestampIso: String,
): String {
    val header = if (entity.kind == AddonKind.JS && entity.jsSource.isNotBlank()) {
        runCatching { JsPluginManifest.parse(entity.jsSource) }.getOrNull()
    } else {
        null
    }
    val pluginId = header?.id ?: entity.addonId
    val pluginVersion = header?.version ?: entity.version
    val secrets = (
        configSecretValues(entity.configJson) +
            configAllValues(entity.configJson) +
            listOfNotNull(configString(entity.configJson, "username"))
        )
        .filter { it.length >= 4 }
        .distinct()
        .sortedByDescending { it.length }
    var lastError = entity.lastError?.trim().orEmpty()
    for (secret in secrets) {
        lastError = lastError.replace(secret, "•••")
    }
    return buildString {
        appendLine("UniFlix diagnostics")
        appendLine("Timestamp: $timestampIso")
        appendLine("App version: ${appVersion.ifBlank { "unknown" }}")
        appendLine(
            "Device: ${deviceModel.ifBlank { "unknown" }} " +
                "(Android ${androidRelease.ifBlank { "unknown" }}, SDK $androidSdk)",
        )
        appendLine("Plugin ID: $pluginId")
        appendLine("Plugin version: ${pluginVersion.ifBlank { "unknown" }}")
        appendLine("Plugin type: ${entity.kind}")
        appendLine("Signed in: ${isAddonSignedIn(entity.configJson)}")
        appendLine("Last error: ${lastError.ifBlank { "none" }}")
    }.trimEnd()
}

/** One addon row in the manager: entity plus whether it is the default. */
data class AddonRow(
    val entity: AddonEntity,
    val isDefault: Boolean,
)

/** Marker a plugin's `login()` throws when Max demands an Arkose challenge. */
internal const val ARKOSE_CHALLENGE_MARKER = "ARKOSE_CHALLENGE "

/** Transient Arkose proof keys: only the token is transient; the public site key persists. */
internal val ARKOSE_CONFIG_KEYS: Set<String> = setOf("arkoseToken")

/** One parsed Arkose challenge: the page inputs the plugin supplied. */
data class ParsedArkoseChallenge(
    val siteKey: String, val apiDomain: String, val blob: String = "", val language: String = "en-US",
)

/**
 * Parses the Arkose challenge marker out of a sign-in failure message: a
 * message that is exactly `ARKOSE_CHALLENGE ` followed by JSON (newer
 * plugins add `"blob"`/`"language"`; older markers default blob "" and
 * language "en-US"). The host's JS provider wraps plugin errors with the
 * display name, so the marker is located anywhere in the message. Null when
 * there is no marker, the JSON is malformed, or siteKey/apiDomain is blank.
 */
internal fun parseArkoseChallenge(message: String?): ParsedArkoseChallenge? {
    val text = message ?: return null
    val markerIndex = text.indexOf(ARKOSE_CHALLENGE_MARKER)
    if (markerIndex < 0) return null
    val jsonText = text.substring(markerIndex + ARKOSE_CHALLENGE_MARKER.length).trim()
    if (jsonText.isBlank()) return null
    val obj = runCatching {
        configJsonFormat.parseToJsonElement(jsonText).jsonObject
    }.getOrNull() ?: return null
    val siteKey = (obj["siteKey"] as? JsonPrimitive)?.content?.trim().orEmpty()
    val apiDomain = (obj["apiDomain"] as? JsonPrimitive)?.content?.trim().orEmpty()
    if (siteKey.isBlank() || apiDomain.isBlank()) return null
    val blob = (obj["blob"] as? JsonPrimitive)?.content.orEmpty()
    val language = (obj["language"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() } ?: "en-US"
    return ParsedArkoseChallenge(siteKey, apiDomain, blob, language)
}

/** Returns [updates] without the one-shot Arkose token, which is never persisted. */
internal fun withoutArkoseKeys(updates: Map<String, String>): Map<String, String> =
    updates.filterKeys { key -> ARKOSE_CONFIG_KEYS.none { it.equals(key, ignoreCase = true) } }

/**
 * A pending Arkose challenge for one addon. [username]/[password] are the
 * credentials just used for the failed sign-in, held in memory only so the
 * solved token can retry the same login automatically; they are never
 * persisted beyond the config the typed sign-in already stored, and the
 * whole request is cleared on success, retry failure, or dismiss.
 */
data class ArkoseChallengeRequest(
    val dbId: Long,
    val siteKey: String,
    val apiDomain: String,
    val username: String,
    val password: String,
    val blob: String = "", val language: String = "en-US",
)

private const val TAG = "AddonsViewModel"

/** Addon manager state: install by URL, enable/disable, default, priority, refresh. */
class AddonsViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = UniflixRepository.get(app)
    private val prefs = AddonPrefs(app)

    /** Resource string via the Application context (same plumbing as [friendlyError]). */
    private fun string(@StringRes resId: Int, vararg formatArgs: Any): String =
        getApplication<Application>().getString(resId, *formatArgs)

    var adding by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    /** dbId of the addon whose `login()` is currently running, or null. */
    var signingInDbId by mutableStateOf<Long?>(null)
        private set
    /** dbId of the addon whose health test is running, or null. */ var testingDbId by mutableStateOf<Long?>(null)
        private set
    /** Pending Arkose challenge awaiting a solved token, or null. In-memory only. */
    var arkoseChallenge by mutableStateOf<ArkoseChallengeRequest?>(null)
        private set

    /** Serializes installs so concurrent imports of one plugin never race. */
    private val importMutex = Mutex()

    /** Serializes refreshes per addon and owns the [refreshing] flag. */
    private val refreshGate = AddonRefreshGate { refreshing = it }

    val addons = combine(repository.addons, prefs.defaultAddonDbId) { entities, defaultId ->
        entities.map { AddonRow(it, it.dbId == defaultId) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Fetches the manifest at [url], validates it, and stores the addon. */
    fun addByUrl(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            importMutex.withLock {
                adding = true
                runCatching {
                    val (base, manifest) = AddonStreamProvider.fetchManifest(url)
                    // Atomic install/update by plugin id in one DAO
                    // transaction; never a stale whole-entity upsert.
                    val result = repository.installAddon(
                        AddonEntity(
                            manifestUrl = "$base/manifest.json", baseUrl = base,
                            addonId = manifest.id, name = manifest.name,
                            version = manifest.version,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                    // Re-adding an installed URL replaces its identity in
                    // place (config/enabled/priority preserved), so report
                    // Updated, not Added.
                    AppMessages.show(
                        when {
                            !result.created && manifest.version.isNotBlank() ->
                                string(R.string.addon_updated_versioned, manifest.name, manifest.version)
                            !result.created -> string(R.string.addon_updated, manifest.name)
                            manifest.version.isNotBlank() ->
                                string(R.string.addon_added_versioned, manifest.name, manifest.version)
                            else -> string(R.string.addon_added, manifest.name)
                        },
                    )
                }.onFailure {
                    Log.error(TAG, "Add addon failed: ${it.message}", it)
                    AppMessages.show(getApplication<Application>().friendlyError(it))
                }
                adding = false
            }
        }
    }

    /** Validates [source] as a JS plugin and stores it. */
    fun addJsPlugin(source: String) {
        if (source.isBlank()) return
        viewModelScope.launch {
            importMutex.withLock {
                adding = true
                runCatching {
                    val manifest = JsPluginManifest.parse(source)
                    // Atomic install/update by plugin id: re-import replaces
                    // source in place (config, enabled, priority, dbId kept).
                    val result = repository.installAddon(
                        AddonEntity(
                            manifestUrl = "js:${manifest.id}", baseUrl = "",
                            addonId = manifest.id, name = manifest.name,
                            version = manifest.version, kind = AddonKind.JS,
                            jsSource = source,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                    AppMessages.show(
                        when {
                            !result.created && manifest.version.isNotBlank() ->
                                string(R.string.addon_updated_versioned, manifest.name, manifest.version)
                            !result.created -> string(R.string.addon_updated, manifest.name)
                            manifest.version.isNotBlank() ->
                                string(R.string.addon_added_versioned, manifest.name, manifest.version)
                            else -> string(R.string.addon_added, manifest.name)
                        },
                    )
                }.onFailure {
                    Log.error(TAG, "Add plugin failed: ${it.message}", it)
                    AppMessages.show(getApplication<Application>().friendlyError(it))
                }
                adding = false
            }
        }
    }

    fun remove(row: AddonRow) {
        viewModelScope.launch {
            repository.deleteAddon(row.entity.dbId)
            if (row.isDefault) prefs.setDefaultAddonDbId(null)
        }
    }

    fun setEnabled(row: AddonRow, enabled: Boolean) {
        viewModelScope.launch {
            repository.setAddonEnabled(row.entity.dbId, enabled)
            // The star must not sit on a disabled addon (resolve skips it):
            // disabling the current default clears the stored default.
            if (!enabled && prefs.defaultAddonDbId.first() == row.entity.dbId) {
                prefs.setDefaultAddonDbId(null)
            }
        }
    }

    fun setDefault(row: AddonRow) {
        viewModelScope.launch {
            prefs.setDefaultAddonDbId(row.entity.dbId)
        }
    }

    fun clearDefault() {
        viewModelScope.launch { prefs.setDefaultAddonDbId(null) }
    }

    /** Swaps priorities with the neighbor above (lower number resolves first). */
    fun moveUp(rows: List<AddonRow>, row: AddonRow) {
        val index = rows.indexOfFirst { it.entity.dbId == row.entity.dbId }
        if (index <= 0) return
        swap(rows[index - 1], row)
    }

    /** Swaps priorities with the neighbor below. */
    fun moveDown(rows: List<AddonRow>, row: AddonRow) {
        val index = rows.indexOfFirst { it.entity.dbId == row.entity.dbId }
        if (index < 0 || index >= rows.lastIndex) return
        swap(row, rows[index + 1])
    }

    private fun swap(upper: AddonRow, lower: AddonRow) {
        viewModelScope.launch {
            repository.swapAddonPriorities(upper.entity.dbId, lower.entity.dbId)
        }
    }

    /** Re-fetches every installed manifest; per-addon failures land on that row's badge. */
    fun refreshAll() {
        viewModelScope.launch {
            refreshGate.all.withLock {
                refreshGate.begin()
                try {
                    val rows = addons.first()
                    var failures = 0
                    var refreshed = 0
                    var attempted = 0
                    for (row in rows) {
                        if (row.entity.kind == AddonKind.JS) continue
                        attempted++
                        refreshGate.mutexFor(row.entity.dbId).withLock {
                            runCatching {
                                val (base, manifest) =
                                    AddonStreamProvider.fetchManifest(row.entity.manifestUrl)
                                // Targeted identity update only: 0 rows means
                                // the addon was deleted mid-refresh — not
                                // refreshed, and it must stay deleted.
                                val updated = repository.updateAddonManifestIdentity(
                                    row.entity.dbId, row.entity.manifestUrl, base, manifest.id,
                                    manifest.name, manifest.version, System.currentTimeMillis(),
                                )
                                if (updated == 1) refreshed++
                            }.onFailure {
                                failures++
                                // A badge-write failure must not abort the
                                // loop or skip the remaining addons.
                                runCatching {
                                    repository.setAddonError(
                                        row.entity.dbId,
                                        getApplication<Application>().friendlyError(it),
                                    )
                                }
                            }
                        }
                    }
                    val message = if (failures == 0) {
                        string(R.string.addons_refreshed, refreshed)
                    } else {
                        string(R.string.addons_refresh_failed, failures, attempted)
                    }
                    AppMessages.show(message)
                } finally {
                    refreshGate.end()
                }
            }
        }
    }

    /** Re-fetches the manifest; updates identity, clears or sets [AddonEntity.lastError]. */
    fun refreshManifest(row: AddonRow) {
        if (row.entity.kind == AddonKind.JS) {
            AppMessages.show(string(R.string.addon_reimport_js, row.entity.name))
            return
        }
        viewModelScope.launch {
            refreshGate.mutexFor(row.entity.dbId).withLock {
                refreshGate.begin()
                try {
                    runCatching {
                        val (base, manifest) = AddonStreamProvider.fetchManifest(row.entity.manifestUrl)
                        val updated = repository.updateAddonManifestIdentity(
                            row.entity.dbId, row.entity.manifestUrl, base, manifest.id,
                            manifest.name, manifest.version, System.currentTimeMillis(),
                        )
                        if (updated == 1) {
                            AppMessages.show(string(R.string.addon_refreshed, manifest.name))
                        } else {
                            // Deleted mid-refresh: not refreshed.
                            AppMessages.show(string(R.string.addon_no_longer_installed, manifest.name))
                        }
                    }.onFailure {
                        val message = getApplication<Application>().friendlyError(it)
                        runCatching { repository.setAddonError(row.entity.dbId, message) }
                        AppMessages.show(message)
                    }
                } finally {
                    refreshGate.end()
                }
            }
        }
    }

    /** Re-resolves identity without changing priority/enabled; reports reachability. */
    fun testAddon(row: AddonRow) {
        if (row.entity.kind == AddonKind.JS) {
            testJsPlugin(row)
            return
        }
        viewModelScope.launch { testingDbId = row.entity.dbId; runCatching {
                AddonStreamProvider.fetchManifest(row.entity.manifestUrl)
                repository.setAddonError(row.entity.dbId, null)
                AppMessages.show(string(R.string.addon_reachable, row.entity.name))
            }.onFailure {
                val message = getApplication<Application>().friendlyError(it)
                repository.setAddonError(row.entity.dbId, message)
                if (it !is ManifestError) Log.error(TAG, "Test addon failed: ${it.message}", it)
                AppMessages.show(message)
            }; testingDbId = null
        }
    }

    /**
     * Runs the plugin health probe (`probe()` when defined, else the
     * login/servers fallback in [JsStreamProvider.probe]); failures land
     * persistently on the row badge (`lastError`, redacted like sign-in).
     */
    private fun testJsPlugin(row: AddonRow) {
        viewModelScope.launch { testingDbId = row.entity.dbId; runCatching {
                val manifest = JsPluginManifest.parse(row.entity.jsSource)
                val provider = JsStreamProvider(
                    manifest = manifest,
                    displayName = row.entity.name,
                    configJson = row.entity.configJson,
                    network = NetworkClientBridge,
                    onSaveConfig = addonConfigSaver(repository, row.entity.dbId)::save,
                )
                val result = provider.probe()
                if (!result.ok) {
                    throw IllegalStateException(result.detail.ifBlank { "health check failed at ${result.stage}" })
                }
                repository.setAddonError(row.entity.dbId, null)
                AppMessages.show(string(R.string.addon_works, row.entity.name, result.detail))
            }.onFailure {
                // An Arkose marker from a probe (no credentials context, no
                // dialog here) becomes the named guidance BEFORE any
                // persistence: the raw marker JSON must never reach lastError.
                val message = if (parseArkoseChallenge(it.message) != null) {
                    string(R.string.arkose_needs_security_check)
                } else {
                    pluginErrorText(it, *configSecretValues(row.entity.configJson).toTypedArray(),
                        fallback = string(R.string.addon_failed_no_message))
                }
                repository.setAddonError(row.entity.dbId, message)
                // Redacted text only, no throwable: the raw message/stack
                // can quote a server reply echoing a stored session secret.
                Log.error(TAG, "Test plugin failed: $message")
                AppMessages.show(message)
            }; testingDbId = null
        }
    }

    /** Redacted diagnostics for [row] on this device, at this moment. */
    fun addonDiagnostics(row: AddonRow): String {
        val app = getApplication<Application>()
        val appVersion = runCatching {
            @Suppress("DEPRECATION")
            app.packageManager.getPackageInfo(app.packageName, 0).versionName
        }.getOrNull().orEmpty()
        return buildAddonDiagnostics(
            entity = row.entity,
            appVersion = appVersion,
            deviceModel = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            androidSdk = Build.VERSION.SDK_INT,
            timestampIso = Instant.now().toString(),
        )
    }

    /** Copies [addonDiagnostics] to the clipboard and confirms via the messenger. */
    fun copyAddonDiagnostics(row: AddonRow) {
        ExternalIntents.copyToClipboard(
            getApplication(), addonDiagnostics(row), "UniFlix diagnostics",
        )
        AppMessages.show(string(R.string.diagnostics_copied))
    }

    fun updateConfig(dbId: Long, config: String) {
        viewModelScope.launch {
            repository.setAddonConfig(dbId, config)
        }
    }

    /**
     * Signs a JS addon out locally via the saver (epoch bump + ordered
     * removal): clears the session keys (see [ADDON_SIGNOUT_KEYS]),
     * keeping the saved username / password and any user-set options
     * (e.g. Netflix `viewableId`) so the next Sign in or lazy resolve can
     * re-login without re-typing. Saves queued before the sign-out are
     * dropped by the epoch bump, so they cannot resurrect a session.
     * There is no server-side logout call in the plugin contract.
     */
    fun signOutAddon(dbId: Long) {
        viewModelScope.launch {
            val entity = repository.addonById(dbId) ?: return@launch
            addonConfigSaver(repository, dbId).signOutNow(ADDON_SIGNOUT_KEYS)
            repository.setAddonError(dbId, null)
            AppMessages.show(string(R.string.signed_out_of, entity.name))
        }
    }

    /**
     * Signs a JS addon in. When the plugin demands an Arkose challenge and
     * no token was supplied for this attempt, the raw marker never reaches
     * `lastError`: on a phone it is exposed as [arkoseChallenge] for the
     * WebView dialog; on TV ([isTv]) it becomes the phone sign-in guidance
     * message instead, since TV has no WebView challenge UI.
     */
    fun signInAddon(dbId: Long, username: String, password: String, isTv: Boolean = false) {
        launchSignIn(dbId, username, password, arkoseToken = null, arkoseSiteKey = null, isTv = isTv)
    }

    /** Retries sign-in with the solved [token]: token stays transient, site key persists. */
    fun signInWithArkoseToken(token: String) {
        val request = arkoseChallenge ?: return
        // Capture first, then clear: the retry must not re-open the dialog,
        // and a rejected/expired token surfaces the plugin's own text below.
        arkoseChallenge = null
        if (token.isBlank()) {
            val message = string(R.string.arkose_security_check_no_token)
            viewModelScope.launch { repository.setAddonError(request.dbId, message) }
            AppMessages.show(message)
            return
        }
        launchSignIn(request.dbId, request.username, request.password, token, request.siteKey, isTv = false)
    }

    /** Drops the pending challenge without retrying (user cancelled). */
    fun dismissArkoseChallenge() { arkoseChallenge = null }

    private fun launchSignIn(
        dbId: Long,
        username: String,
        password: String,
        arkoseToken: String?,
        arkoseSiteKey: String?,
        isTv: Boolean,
    ) {
        viewModelScope.launch {
            signingInDbId = dbId
            var storedConfigJson = "{}"
            runCatching {
                val entity = repository.addonById(dbId) ?: error("Addon not found")
                storedConfigJson = entity.configJson
                var providerConfig =
                    mergeConfigJson(entity.configJson, mapOf("username" to username, "password" to password))
                if (arkoseToken != null && arkoseSiteKey != null) {
                    // Transient only: handed to this login() call, never persisted below.
                    providerConfig = mergeConfigJson(
                        providerConfig, mapOf("arkoseToken" to arkoseToken, "arkoseSiteKey" to arkoseSiteKey),
                    )
                }
                val manifest = JsPluginManifest.parse(entity.jsSource)
                val saver = addonConfigSaver(repository, dbId)
                val provider = JsStreamProvider(
                    manifest = manifest,
                    displayName = entity.name,
                    configJson = providerConfig,
                    network = NetworkClientBridge,
                    // Mid-call saves persist like resolve; the Arkose token is stripped, the site key may persist.
                    onSaveConfig = { updates -> saver.save(withoutArkoseKeys(updates)) },
                )
                val session = provider.login()
                // Merge (never overwrite the stale snapshot); strip the token, keep credentials + session.
                saver.mergeNow(
                    mapOf("username" to username, "password" to password) +
                        withoutArkoseKeys(session),
                )
                if (arkoseChallenge?.dbId == dbId) arkoseChallenge = null
                repository.setAddonError(dbId, null)
                AppMessages.show(string(R.string.signed_in_to, entity.name))
            }.onFailure {
                // Intercept the challenge marker only when no token was
                // supplied this attempt. A retried login that fails — even
                // if it somehow re-throws the marker — falls through to the
                // plugin's named rejected/expired text shown verbatim below.
                val challenge = if (arkoseToken == null) parseArkoseChallenge(it.message) else null
                if (challenge != null) {
                    if (isTv) {
                        val message = string(R.string.arkose_tv_phone_sign_in)
                        repository.setAddonError(dbId, message)
                        AppMessages.show(message)
                    } else {
                        arkoseChallenge = ArkoseChallengeRequest(
                            dbId = dbId,
                            siteKey = challenge.siteKey,
                            apiDomain = challenge.apiDomain,
                            username = username,
                            password = password,
                            blob = challenge.blob,
                            language = challenge.language,
                        )
                        repository.setAddonError(dbId, null)
                    }
                    signingInDbId = null
                    return@launch
                }
                // Verbatim plugin/server text, persisted on the row badge
                // (lastError) as well as shown, so it survives the message.
                // Redact the typed credentials, the one-shot Arkose token,
                // AND every session secret already stored in the config: a
                // server reply quoting its own issued token/cookie back
                // must not persist either.
                val secrets = listOf(username, password) +
                    listOfNotNull(arkoseToken) + configSecretValues(storedConfigJson)
                val message = pluginErrorText(
                    it, *secrets.toTypedArray(),
                    fallback = string(R.string.addon_failed_no_message),
                )
                repository.setAddonError(dbId, message)
                Log.error(TAG, "Addon sign-in failed: $message")
                AppMessages.show(message)
            }
            signingInDbId = null
        }
    }
}
