package com.vayunmathur.uniflix.platform

import android.content.Context
import android.net.Uri
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.domain.JsPluginManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private val configJsonFormat = Json { ignoreUnknownKeys = true }

private const val MAX_CONFIG_ENTRIES = 64
private const val MAX_CONFIG_KEY_CHARS = 128
private const val MAX_CONFIG_VALUE_CHARS = 262_144
private const val MAX_CONFIG_JSON_CHARS = 524_288
private const val MAX_JS_PLUGIN_FILE_BYTES = 16 * 1024 * 1024
private const val IO_COPY_BUFFER_BYTES = 8 * 1024
private const val BYTES_PER_MIB = 1024 * 1024
private const val ASCII_CONTROL_LIMIT = 0x20
private const val ASCII_DEL = 0x7F
private const val MAX_PLUGIN_ERROR_CHARS = 280
private const val PLUGIN_ERROR_ELLIPSIS_CHARS = 3
private const val MIN_REDACTABLE_SECRET_CHARS = 4

/** Reads a user-picked `.js` plugin file from [uri] up to [MAX_JS_PLUGIN_FILE_BYTES]. */
internal fun readBoundedJsPluginText(
    context: Context,
    uri: Uri,
): String {
    val stream =
        context.contentResolver.openInputStream(uri)
            ?: error("Could not read file")
    return stream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(IO_COPY_BUFFER_BYTES)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > MAX_JS_PLUGIN_FILE_BYTES) {
                error("Plugin file is too large (max ${MAX_JS_PLUGIN_FILE_BYTES / BYTES_PER_MIB} MiB)")
            }
            out.write(buf, 0, read)
        }
        out.toString(Charsets.UTF_8.name())
    }
}

/** Keys a plugin-supplied config merge must never write (JS prototype-pollution names). */
private val FORBIDDEN_CONFIG_KEYS =
    setOf(
        "__proto__",
        "__definegetter__",
        "__definesetter__",
        "constructor",
        "prototype",
    )

/** True when a plugin-supplied config entry is safe to persist. */
internal fun isPersistableConfigEntry(
    key: String,
    value: String,
): Boolean =
    key.isNotBlank() &&
        key.length <= MAX_CONFIG_KEY_CHARS &&
        key.lowercase() !in FORBIDDEN_CONFIG_KEYS &&
        key.none { it.code < ASCII_CONTROL_LIMIT || it.code == ASCII_DEL } &&
        value.length <= MAX_CONFIG_VALUE_CHARS &&
        value.none { it.code == 0 }

/**
 * Merges [updates] into config JSON. Blank keys drop; a blank *value* deletes its key instead of
 * storing `""` — plugins emit `""` to clear (revoked tokens, `saveSession` padding), and every
 * reader treats `""` as absent (`configKeys` keeps only non-blank values, JS reads fields as
 * falsy, UI maps missing to `""`).
 */
internal fun mergeConfigJson(
    configJson: String,
    updates: Map<String, String>,
): String {
    val base =
        runCatching {
            configJsonFormat.parseToJsonElement(configJson).jsonObject
        }.getOrDefault(JsonObject(emptyMap()))
    val merged = base.toMutableMap()
    for ((key, value) in updates) {
        applyConfigUpdate(merged, key, value)
    }
    return JsonObject(merged).toString()
}

private fun applyConfigUpdate(
    merged: MutableMap<String, JsonElement>,
    key: String,
    value: String,
) {
    if (!isPersistableConfigEntry(key, value)) return
    if (value.isBlank()) {
        merged.remove(key)
        return
    }
    if (key !in merged && merged.size >= MAX_CONFIG_ENTRIES) return
    merged[key] = JsonPrimitive(value)
    if (JsonObject(merged).toString().length > MAX_CONFIG_JSON_CHARS) merged.remove(key)
}

/**
 * Serialized best-effort persistence for plugin session saves (`__usaveconfig` / resolve
 * `session`). [save] only enqueues (the JS callback is synchronous); the read-merge-write runs
 * under a per-addon mutex against the *current* stored config, and a save for a deleted addon
 * drops instead of resurrecting its row. Ordering/epoch: [mergeNow] enqueues on the same queue as
 * [save] and awaits, so execution order matches enqueue order — queued mid-call saves run before
 * a sign-in's final merge, never after it. [save] captures the sign-out epoch at enqueue and drops
 * if [signOutNow] bumped it before execution; [mergeNow] is not epoch-filtered, so a sign-in
 * merging after a sign-out during its flight still lands (it postdates it).
 */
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

    /**
     * Bumps the epoch, then enqueues removal of [keys] behind queued saves and awaits it; an
     * executing save finishes first, then loses its session keys. Credentials/options kept; gone
     * addon drops.
     */
    suspend fun signOutNow(keys: Set<String>) {
        epochFor(dbId).incrementAndGet()
        if (keys.isEmpty()) return
        scope
            .async {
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
    private suspend fun mergeLocked(
        updates: Map<String, String>,
        capturedEpoch: Long? = null,
    ) {
        mutexFor(dbId).withLock {
            if (capturedEpoch != null && capturedEpoch != epochFor(dbId).get()) return
            val current = loadConfig() ?: return
            saveConfig(mergeConfigJson(current, updates))
        }
    }

    /** Shared constants and helpers for AddonConfigSaver. */
    companion object {
        private val mutexes = ConcurrentHashMap<Long, Mutex>()
        private val epochs = ConcurrentHashMap<Long, AtomicLong>()
        private val sharedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        private fun mutexFor(dbId: Long): Mutex = mutexes.computeIfAbsent(dbId) { Mutex() }

        private fun epochFor(dbId: Long): AtomicLong = epochs.computeIfAbsent(dbId) { AtomicLong() }
    }
}

/** Builds the repository-backed [AddonConfigSaver] for one installed addon. */
internal fun addonConfigSaver(
    repository: UniflixRepository,
    dbId: Long,
): AddonConfigSaver =
    AddonConfigSaver(
        dbId = dbId,
        loadConfig = { repository.addonById(dbId)?.configJson },
        saveConfig = { merged -> repository.setAddonConfig(dbId, merged) },
    )

/** Reads one string field from a config JSON object string, or null. */
internal fun configString(
    configJson: String,
    key: String,
): String? =
    runCatching {
        configJsonFormat
            .parseToJsonElement(configJson)
            .jsonObject[key]
            ?.let { (it as? JsonPrimitive)?.content }
    }.getOrNull()

/** Returns [configJson] with [keys] removed; other keys (credentials, options) are kept. */
internal fun removeConfigKeys(
    configJson: String,
    keys: Set<String>,
): String {
    val base =
        runCatching {
            configJsonFormat.parseToJsonElement(configJson).jsonObject
        }.getOrDefault(JsonObject(emptyMap()))
    return JsonObject(base.filterKeys { it !in keys }).toString()
}

/**
 * The plugin's own error text for the UI/badge, verbatim except [secrets] redacted and a 280-char
 * cap. JS plugins deliberately surface the server's reply (status + body excerpt); mapping that
 * through `friendlyError` would replace it with a generic string and hide why sign-in failed, so
 * JS-addon failures use this instead. URL-addon failures keep `friendlyError`.
 */
internal fun pluginErrorText(
    error: Throwable?,
    vararg secrets: String,
    fallback: String = "Addon failed.",
): String {
    var text = error?.message?.trim().orEmpty()
    if (text.isBlank()) text = fallback
    // Longest first so a short secret cannot partially unmask a longer one.
    for (secret in secrets.filter { it.isNotBlank() }.sortedByDescending { it.length }) {
        text = text.replace(secret, "•••")
    }
    return if (text.length > MAX_PLUGIN_ERROR_CHARS) {
        text.take(MAX_PLUGIN_ERROR_CHARS - PLUGIN_ERROR_ELLIPSIS_CHARS).trimEnd() + "…"
    } else {
        text
    }
}

/**
 * Session-secret values stored in [configJson] that a server reply could quote back into an error
 * message (cookie values, access/refresh/master tokens, assertions, HMAC keys, API keys,
 * passwords). [pluginErrorText] callers pass these alongside any freshly typed credentials so a
 * quoted token never persists in `lastError` or a log line. Values under 4 chars are skipped.
 */
internal fun configSecretValues(configJson: String): List<String> =
    runCatching {
        configJsonFormat.parseToJsonElement(configJson).jsonObject.entries.mapNotNull { (key, value) ->
            val text = (value as? JsonPrimitive)?.content ?: return@mapNotNull null
            val lower = key.lowercase()
            val secretKey =
                key in ADDON_SESSION_KEYS ||
                    key == "password" ||
                    listOf("token", "cookie", "password", "secret", "assertion", "hmac", "apikey", "api_key", "session")
                        .any { it in lower }
            if (secretKey && text.length >= MIN_REDACTABLE_SECRET_CHARS) text else null
        }
    }.getOrDefault(emptyList())

/** Every string value stored in [configJson], for export-time redaction. */
internal fun configAllValues(configJson: String): List<String> =
    runCatching {
        configJsonFormat
            .parseToJsonElement(configJson)
            .jsonObject
            .values
            .mapNotNull { (it as? JsonPrimitive)?.content }
            .filter { it.length >= MIN_REDACTABLE_SECRET_CHARS }
    }.getOrDefault(emptyList())

/**
 * Redacted diagnostic block for one addon, safe to paste into a bug report.
 *
 * Contains only: plugin id and version (for a JS plugin, re-read from the `jsSource` header so a
 * stale stored version cannot mislead), whether the addon is signed in, the stored
 * [AddonEntity.lastError] re-redacted with every stored config value, the UniFlix app version,
 * the device model and Android version, and [timestampIso].
 */
internal fun buildAddonDiagnostics(
    entity: AddonEntity,
    appVersion: String,
    deviceModel: String,
    androidRelease: String,
    androidSdk: Int,
    timestampIso: String,
): String {
    val header =
        if (entity.kind == AddonKind.JS && entity.jsSource.isNotBlank()) {
            runCatching { JsPluginManifest.parse(entity.jsSource) }.getOrNull()
        } else {
            null
        }
    val pluginId = header?.id ?: entity.addonId
    val pluginVersion = header?.version ?: entity.version
    val rawSecrets =
        configSecretValues(entity.configJson) +
            configAllValues(entity.configJson) +
            listOfNotNull(configString(entity.configJson, "username"))
    val secrets =
        rawSecrets
            .filter { it.length >= MIN_REDACTABLE_SECRET_CHARS }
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
