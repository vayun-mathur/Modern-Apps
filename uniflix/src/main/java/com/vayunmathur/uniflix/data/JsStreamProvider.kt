package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.DrmInfo
import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.ProbeResult
import com.vayunmathur.uniflix.domain.StreamProvider
import com.vayunmathur.uniflix.domain.SubtitleTrack
import com.vayunmathur.uniflix.domain.VideoSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class JsResolveArgs(
    val tmdb: Int,
    val type: String,
    val season: Int = 0,
    val episode: Int = 0,
    val server: String? = null,
    val config: String = "{}",
    /** Catalog title from the app's keyless TMDB proxy, so plugins need no TMDB key of their own. */
    val title: String = "",
    val year: Int? = null,
)

@Serializable
private data class JsResolveResult(
    val streamUrl: String = "",
    val title: String = "",
    val subtitles: List<JsSubtitle> = emptyList(),
    /** Licence URL for a DRM-protected stream; empty for clear streams. */
    val licenseUrl: String = "",
    val drmScheme: String = "widevine",
    val licenseHeaders: Map<String, String> = emptyMap(),
    /** Extra headers for the stream request itself (e.g. session cookie). */
    val headers: Map<String, String> = emptyMap(),
    /**
     * Refreshed session key-values from a re-login inside `resolve()`, for
     * the caller to merge into the stored config. Optional and string-valued,
     * mirroring `login()`'s return, so existing plugins are unaffected.
     */
    val session: Map<String, String> = emptyMap(),
) {
    fun toVideoSource(fallbackTitle: String): VideoSource? {
        // Plugin output is untrimmed JSON text: stray padding on a URL or a
        // blank header value would fail only at request time on device, so
        // normalise here, at the one mapping every plugin result crosses.
        val stream = streamUrl.trim()
        if (stream.isBlank()) return null
        val scheme = drmScheme.trim().lowercase().ifBlank { "widevine" }
        val licence = licenseUrl.trim()
        if (licence.isNotBlank() && scheme != "widevine") {
            throw IllegalArgumentException(
                "unsupported drmScheme '$drmScheme' (only 'widevine' is playable)",
            )
        }
        return VideoSource(
            streamUrl = stream,
            title = title.ifBlank { fallbackTitle },
            subtitles = subtitles.mapNotNull {
                val url = it.url.trim()
                if (url.isBlank()) null
                else SubtitleTrack(
                    language = it.language.trim().ifBlank { "en" },
                    displayName = it.displayName.ifBlank { it.language },
                    url = url,
                )
            },
            drm = if (licence.isBlank()) {
                null
            } else {
                DrmInfo(
                    licenseUrl = licence,
                    scheme = scheme,
                    headers = cleanHeaders(licenseHeaders),
                )
            },
            headers = cleanHeaders(headers),
        )
    }
}

/** Drops blank names/values and trims names; a blank value is never a usable HTTP header. */
private fun cleanHeaders(headers: Map<String, String>): Map<String, String> =
    headers.entries.mapNotNull { (name, value) ->
        val key = name.trim()
        if (key.isBlank() || value.isBlank()) null else key to value
    }.toMap()

@Serializable
private data class JsProbeResult(
    val ok: Boolean = false,
    val stage: String = "",
    val detail: String = "",
    /** Refreshed session key-values from a re-login inside `probe()`. */
    val session: Map<String, String> = emptyMap(),
)

@Serializable
private data class JsSubtitle(
    val language: String = "",
    val displayName: String = "",
    val url: String = "",
)

private val pluginJson = Json { ignoreUnknownKeys = true }

/** Per-engine-call cap, matching the engine default; [JsStreamProvider.probe] narrows it to its remaining budget. */
private const val PROVIDER_ENGINE_TIMEOUT_MS = 30_000L

/** One overall cap for a whole probe (plugin probe plus any login/servers fallback). */
private const val DEFAULT_PROBE_BUDGET_MS = 45_000L

private val FORBIDDEN_SESSION_KEYS = setOf("__proto__", "__definegetter__", "__definesetter__", "constructor", "prototype")

/**
 * An installable JavaScript plugin as a [StreamProvider].
 *
 * Delegates resolution to [JsPluginEngine]: builds JSON args from the catalog
 * id, calls the plugin's `resolve()`/`servers()`/`alternates()`, and maps the
 * returned JSON onto [VideoSource]. All failures are wrapped with the plugin
 * name so the registry's per-addon error badge reads correctly.
 */
/**
 * Named text replacing the raw `ARKOSE_CHALLENGE {json}` marker outside the
 * sign-in path. Probe/resolve failures have no credentials context and must
 * never surface the marker JSON (it carries the one-time blob); the detail
 * screen's Sign in is where the challenge is completed.
 */
internal const val ARKOSE_CHALLENGE_REQUIRED_MESSAGE =
    "Max needs a security check — open the Max addon and Sign in again to complete it"

/** True when [message] carries a parseable Arkose challenge marker. */
internal fun isArkoseChallengeMarker(message: String?): Boolean {
    val text = message ?: return false
    val markerIndex = text.indexOf("ARKOSE_CHALLENGE ")
    if (markerIndex < 0) return false
    val obj = runCatching {
        pluginJson.parseToJsonElement(
            text.substring(markerIndex + "ARKOSE_CHALLENGE ".length).trim(),
        ) as? kotlinx.serialization.json.JsonObject
    }.getOrNull() ?: return false
    fun field(key: String) =
        (obj[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
    return field("siteKey").isNotBlank() && field("apiDomain").isNotBlank()
}

class JsStreamProvider(
    private val manifest: JsPluginManifest,
    private val displayName: String,
    private val configJson: String = "{}",
    private val network: NetworkBridge = NetworkClientBridge,
    /**
     * Catalog title/year for a TMDB id from the app's keyless TMDB proxy
     * (the server holds the TMDB key), so plugins never need a key of
     * their own. Null when the catalog page cannot be loaded.
     */
    private val titleFor: suspend (tmdbId: Int, mediaType: MediaType) -> Pair<String, Int?>? =
        { _, _ -> null },
    /**
     * Persists refreshed session key-values a plugin reports mid-call, via
     * `__usaveconfig` or a resolve result's `session` field. Null callers keep
     * the previous behaviour (the values are simply dropped).
     */
    private val onSaveConfig: ((Map<String, String>) -> Unit)? = null,
    /** Widevine fixtures for unit tests; production uses the platform CDM. */
    private val widevineKeyRequest: (() -> String)? = null,
    private val widevineCrypto: WidevineCrypto? = null,
    /** Overall cap for one [probe] (probe-then-fallback chain); injectable for tests. */
    private val probeBudgetMs: Long = DEFAULT_PROBE_BUDGET_MS,
) : StreamProvider() {
    override val name: String get() = displayName
    override val supports4k: Boolean = false

    private fun engine(timeoutMs: Long = PROVIDER_ENGINE_TIMEOUT_MS) =
        if (widevineKeyRequest != null || widevineCrypto != null) {
            JsPluginEngine(
                manifest, network, timeoutMs = timeoutMs, bridgeTimeoutMs = timeoutMs,
                saveConfig = onSaveConfig,
                widevineKeyRequest = widevineKeyRequest ?: { WidevineBridge.keyRequestJson() },
                widevineCrypto = widevineCrypto ?: WidevineBridgeCrypto,
            )
        } else {
            JsPluginEngine(
                manifest, network, timeoutMs = timeoutMs, bridgeTimeoutMs = timeoutMs,
                saveConfig = onSaveConfig,
            )
        }

    /** A persistence failure must never lose an otherwise playable stream. */
    private fun persistSession(session: Map<String, String>) {
        // `__usaveconfig` already validates in the engine; the resolve-result
        // `session` field arrives as decoded JSON, so apply the same bounds
        // here: no blank/forbidden keys, no credential overwrite, bounded
        // entry count and value size.
        val filtered = session.entries
            .filter { (key, value) ->
                key.isNotBlank() && key.length <= 128 &&
                    key.lowercase() !in FORBIDDEN_SESSION_KEYS &&
                    !key.equals("username", ignoreCase = true) &&
                    !key.equals("password", ignoreCase = true) &&
                    value.length <= 262_144
            }
            .take(64)
            .associate { it.key to it.value }
        if (filtered.isEmpty()) return
        runCatching { onSaveConfig?.invoke(filtered) }
    }

    private suspend fun argsJson(
        tmdbId: Int,
        mediaType: MediaType,
        season: Int,
        episode: Int,
        server: String?,
    ): String {
        val catalog = try {
            titleFor(tmdbId, mediaType)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return pluginJson.encodeToString(
            JsResolveArgs.serializer(),
            JsResolveArgs(
                tmdb = tmdbId,
                type = if (mediaType == MediaType.TV) "series" else "movie",
                season = season,
                episode = episode,
                server = server,
                config = configJson,
                title = catalog?.first ?: "",
                year = catalog?.second,
            ),
        )
    }

    override suspend fun resolve(
        tmdbId: Int,
        mediaType: MediaType,
        season: Int,
        episode: Int,
        server: String?,
    ): VideoSource {
        val args = argsJson(tmdbId, mediaType, season, episode, server)
        val raw = runCatching { engine().resolve(args) }.getOrElse { failResolve(wrap(it, replaceArkoseMarker = true)) }
        val result = runCatching {
            pluginJson.decodeFromString(JsResolveResult.serializer(), raw)
        }.getOrElse { failResolve(wrap("returned malformed result: ${it.message}")) }
        persistSession(result.session)
        val source = runCatching { result.toVideoSource(displayName) }
            .getOrElse { failResolve(wrap(it.message ?: "returned an unusable result")) }
        return source ?: failResolve(wrap("has no streams for this title"))
    }

    override suspend fun alternates(
        tmdbId: Int,
        mediaType: MediaType,
        season: Int,
        episode: Int,
    ): List<VideoSource> {
        val args = argsJson(tmdbId, mediaType, season, episode, server = null)
        val raw = try {
            engine().alternates(args)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return emptyList()
        }
        if (raw.isBlank()) return emptyList()
        val list = runCatching {
            pluginJson.decodeFromString<List<JsResolveResult>>(raw)
        }.getOrDefault(emptyList())
        list.forEach { persistSession(it.session) }
        return list.mapNotNull { runCatching { it.toVideoSource(displayName) }.getOrNull() }
    }

    override suspend fun servers(): List<String> = serversWith(engine())

    private suspend fun serversWith(engine: JsPluginEngine): List<String> {
        val raw = runCatching { engine.servers() }.getOrElse { failResolve(wrap(it, replaceArkoseMarker = true)) }
        return runCatching {
            pluginJson.decodeFromString<List<String>>(raw)
        }.getOrElse { failResolve(wrap("returned malformed servers: ${it.message}")) }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * Health probe: the plugin's optional `probe(config)` when defined
     * (session validity plus a search-only catalog check, no playback),
     * otherwise a host fallback — `login()` when credentials are stored,
     * else `servers()`. The whole chain shares one overall cap
     * ([probeBudgetMs], 45 s by default): each engine in the chain is
     * created with only the remaining budget as its timeout, instead of
     * two sequential 30 s engine budgets stacking to 60 s.
     */
    override suspend fun probe(): ProbeResult {
        val deadlineNanos = System.nanoTime() + probeBudgetMs * 1_000_000L
        fun budgetEngine(): JsPluginEngine {
            val remainingMs = ((deadlineNanos - System.nanoTime()) / 1_000_000L)
                .coerceIn(1L, PROVIDER_ENGINE_TIMEOUT_MS)
            return engine(remainingMs)
        }
        val raw = runCatching { budgetEngine().probe(configJson) }.getOrElse { failResolve(wrap(it, replaceArkoseMarker = true)) }
        if (raw.isNotBlank()) {
            val decoded = runCatching {
                pluginJson.decodeFromString(JsProbeResult.serializer(), raw)
            }.getOrElse { failResolve(wrap("returned malformed probe result: ${it.message}")) }
            persistSession(decoded.session)
            return ProbeResult(
                ok = decoded.ok,
                stage = decoded.stage.ifBlank { "probe" },
                detail = if (isArkoseChallengeMarker(decoded.detail)) {
                    ARKOSE_CHALLENGE_REQUIRED_MESSAGE
                } else {
                    decoded.detail.ifBlank {
                        if (decoded.ok) "health check passed" else "health check failed"
                    }
                },
            )
        }
        return fallbackProbe(budgetEngine())
    }

    /** Login-only (or servers-only) health check for plugins without `probe()`. */
    private suspend fun fallbackProbe(engine: JsPluginEngine): ProbeResult {
        val config = runCatching {
            pluginJson.parseToJsonElement(configJson) as? kotlinx.serialization.json.JsonObject
        }.getOrNull()
        fun field(key: String): String =
            (config?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
        if (field("username").isNotBlank() && field("password").isNotBlank()) {
            val session = loginWith(engine)
            persistSession(session)
            return ProbeResult(true, "login", "sign-in succeeded (plugin has no probe; login-only check)")
        }
        val names = serversWith(engine)
        return if (names.isNotEmpty()) {
            ProbeResult(true, "servers", "plugin responded (no probe; servers-only check)")
        } else {
            ProbeResult(false, "servers", "plugin listed no servers (no probe defined)")
        }
    }

    /**
     * Exchanges the credentials in this provider's config for session
     * details via the plugin's `login()`. Returns config key-values to
     * merge into the stored addon config (e.g. a session cookie).
     */
    suspend fun login(): Map<String, String> = loginWith(engine())

    private suspend fun loginWith(engine: JsPluginEngine): Map<String, String> {
        val raw = runCatching { engine.login(configJson) }.getOrElse { failResolve(wrap(it)) }
        val decoded = runCatching {
            pluginJson.decodeFromString<Map<String, String>>(raw)
        }.getOrElse { failResolve(wrap("returned malformed login result: ${it.message}")) }
        // The host writes credentials itself at sign-in; a login result
        // must never rewrite them, and inherits the session-save bounds.
        return decoded.entries
            .filter { (key, value) ->
                key.isNotBlank() && key.length <= 128 &&
                    key.lowercase() !in FORBIDDEN_SESSION_KEYS &&
                    !key.equals("username", ignoreCase = true) &&
                    !key.equals("password", ignoreCase = true) &&
                    value.length <= 262_144
            }
            .take(64)
            .associate { it.key to it.value }
    }

    /** Throws [t]; keeps throw sites out of the resolve paths. */
    private fun failResolve(t: Throwable): Nothing = throw t

    /**
     * Secret-bearing values from this provider's config (credentials and
     * stored session keys). A plugin error echoes the server reply, which
     * can quote a token/cookie the server itself issued; those values must
     * not reach `resolveError`, `lastError`, or logs through this provider.
     */
    private val configSecrets: List<String> by lazy {
        runCatching {
            val obj = pluginJson.parseToJsonElement(configJson) as? kotlinx.serialization.json.JsonObject
            obj?.entries?.mapNotNull { (key, value) ->
                val text = (value as? kotlinx.serialization.json.JsonPrimitive)?.content
                    ?: return@mapNotNull null
                val lower = key.lowercase()
                val secretKey = listOf(
                    "token", "cookie", "password", "secret", "assertion", "hmac", "apikey", "api_key", "session",
                ).any { it in lower } || key == "password"
                if (secretKey && text.length >= 4) text else null
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun redacted(message: String?): String? {
        var text = message ?: return null
        for (secret in configSecrets.sortedByDescending { it.length }) {
            text = text.replace(secret, "•••")
        }
        return text
    }

    private fun wrap(cause: Throwable, replaceArkoseMarker: Boolean = false): Throwable {
        // Cancellation must never be relabeled as a plugin failure: the
        // registry's guard (and structured concurrency) depend on seeing it.
        if (cause is CancellationException) throw cause
        // Login keeps the raw marker (the sign-in path parses and completes
        // it); every other path surfaces the named text, never the JSON.
        if (replaceArkoseMarker && isArkoseChallengeMarker(cause.message)) {
            return IllegalStateException(ARKOSE_CHALLENGE_REQUIRED_MESSAGE, cause)
        }
        return if (cause.message?.startsWith("'$displayName'") == true) {
            IllegalStateException(redacted(cause.message) ?: cause.message, cause)
        } else {
            IllegalStateException("'$displayName' failed: ${redacted(cause.message)}", cause)
        }
    }

    private fun wrap(message: String): Throwable =
        IllegalStateException("'$displayName' ${redacted(message)}")
}
