package com.vayunmathur.appstore.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.net.ssl.SSLSocketFactory

/** Structured reason a package was omitted from our pre-filtered F-Droid or IzzyOnDroid mirror. */
enum class FilteredReason(
    val wireKey: String,
) {
    NOT_REPRODUCIBLE("not_reproducible"),
    TARGET_SDK("target_sdk"),
    NOT_REPRODUCIBLE_AND_TARGET_SDK("not_reproducible_and_target_sdk"),
    UNSUPPORTED_ABI("unsupported_abi"),
    ;

    /** Lookup helpers for wire-format reason strings from `filtered.json`. */
    companion object {
        fun fromWireKey(key: String?): FilteredReason? = entries.firstOrNull { it.wireKey == key }
    }
}

/** One filtered-out package record parsed from a mirror's `filtered.json` sidecar. */
data class FilteredPackageEntry(
    val packageName: String,
    val source: AppSource,
    val reason: FilteredReason,
    val name: String? = null,
    val targetSdk: Int? = null,
    val minTargetSdk: Int? = null,
)

/**
 * Lightweight, in-memory cached lookup over our first-party F-Droid and IzzyOnDroid
 * `filtered.json` sidecars on `static.maproj.org`.
 *
 * Used when a user opens an external deep link to an app that our pre-filtered mirrors
 * excluded (lack of reproducible builds, outdated `targetSdkVersion`, or unsupported ABI),
 * so the store can explain why it is hidden instead of showing a blank or generic error.
 * Network errors, 404s, and malformed payloads degrade gracefully to `null`.
 */
class FilteredRepoLookup internal constructor(
    private val fetchJson: suspend (AppSource, String) -> String?,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
) {
    constructor(context: Context) : this(
        fetchJson = defaultFetcher(context.applicationContext),
    )

    private data class CachedTable(
        val fetchedAtMs: Long,
        val entries: Map<String, FilteredPackageEntry>,
    )

    private val cache = mutableMapOf<AppSource, CachedTable>()
    private val fetchMutex = Mutex()

    /**
     * Look up [packageName] in the relevant `filtered.json` sidecar(s).
     *
     * When [preferredSource] is [AppSource.FDROID] or [AppSource.IZZY], only that repo's
     * sidecar is consulted; otherwise F-Droid is checked first, then IzzyOnDroid.
     */
    suspend fun lookup(
        packageName: String,
        preferredSource: AppSource? = null,
    ): FilteredPackageEntry? {
        if (preferredSource == AppSource.FDROID || preferredSource == AppSource.IZZY) {
            return lookupInRepo(packageName, preferredSource)
        }
        return lookupInRepo(packageName, AppSource.FDROID)
            ?: lookupInRepo(packageName, AppSource.IZZY)
    }

    /** Look up [packageName] specifically in [source]'s `filtered.json` sidecar. */
    suspend fun lookupInRepo(
        packageName: String,
        source: AppSource,
    ): FilteredPackageEntry? {
        val table = loadTable(source) ?: return null
        return table[packageName]
    }

    private suspend fun loadTable(source: AppSource): Map<String, FilteredPackageEntry>? {
        val url = urlFor(source) ?: return null
        cachedIfFresh(source, clockMs())?.let { return it }
        return fetchMutex.withLock {
            val now = clockMs()
            cachedIfFresh(source, now)?.let { return@withLock it }
            val raw =
                try {
                    fetchJson(source, url)
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.dev(TAG, "Filtered sidecar fetch failed for $source: ${expected.message}")
                    null
                } ?: return@withLock null
            val parsed = parseFilteredJson(raw, source) ?: return@withLock null
            synchronized(cache) {
                cache[source] = CachedTable(fetchedAtMs = now, entries = parsed)
            }
            parsed
        }
    }

    private fun cachedIfFresh(
        source: AppSource,
        nowMs: Long,
    ): Map<String, FilteredPackageEntry>? =
        synchronized(cache) {
            val cached = cache[source] ?: return null
            if (nowMs - cached.fetchedAtMs < cacheTtlMs) cached.entries else null
        }

    /** URL mapping and non-throwing JSON decoder for `filtered.json` sidecars. */
    companion object {
        private const val TAG = "FilteredRepoLookup"
        internal const val SUPPORTED_SCHEMA = 1
        internal const val DEFAULT_CACHE_TTL_MS = 60L * 60L * 1000L
        private const val FETCH_TIMEOUT_MS = 5_000L
        private const val MAX_FILTERED_JSON_BYTES = 2L * 1024L * 1024L
        private const val HTTP_OK = 200

        private val json = Json { ignoreUnknownKeys = true }

        /** Sidecar URL for [source], or null for sources that do not publish `filtered.json`. */
        fun urlFor(source: AppSource): String? =
            when (source) {
                AppSource.FDROID -> "${DefaultRepos.FDROID.url}/filtered.json"
                AppSource.IZZY -> "${DefaultRepos.IZZY.url}/filtered.json"
                else -> null
            }

        /**
         * Decode a `filtered.json` payload into a `packageName -> entry` map.
         *
         * Never throws: malformed JSON or unsupported schema versions return `null`,
         * and entries with unrecognized reasons are skipped for forward compatibility.
         */
        fun parseFilteredJson(
            raw: String,
            source: AppSource,
        ): Map<String, FilteredPackageEntry>? {
            val payload =
                runCatching { json.decodeFromString<FilteredJsonPayload>(raw) }.getOrNull()
                    ?: return null
            if (payload.schema != SUPPORTED_SCHEMA) return null
            val out = LinkedHashMap<String, FilteredPackageEntry>(payload.packages.size)
            for ((pkg, entry) in payload.packages) {
                val reason = if (pkg.isNotBlank()) FilteredReason.fromWireKey(entry.reason) else null
                if (reason != null) {
                    out[pkg] =
                        FilteredPackageEntry(
                            packageName = pkg,
                            source = source,
                            reason = reason,
                            name = entry.name?.trim()?.takeIf { it.isNotEmpty() },
                            targetSdk = entry.targetSdk?.takeIf { it > 0 },
                            minTargetSdk = entry.minTargetSdk?.takeIf { it > 0 },
                        )
                }
            }
            return out
        }

        private fun defaultFetcher(appContext: Context): suspend (AppSource, String) -> String? =
            { _, url ->
                val factory: SSLSocketFactory? =
                    runCatching {
                        resolveTrustSocketFactory(appContext, TrustBundle.FIRST_PARTY)
                    }.getOrNull()
                if (factory == null) {
                    null
                } else {
                    val response =
                        NetworkClient.execute(
                            url = url,
                            method = "GET",
                            connectTimeoutMs = FETCH_TIMEOUT_MS,
                            readTimeoutMs = FETCH_TIMEOUT_MS,
                            callTimeoutMs = FETCH_TIMEOUT_MS,
                            sslSocketFactory = factory,
                            maxBodyBytes = MAX_FILTERED_JSON_BYTES,
                        )
                    if (response.status == HTTP_OK) response.text else null
                }
            }
    }
}

@Serializable
private data class FilteredJsonPayload(
    val schema: Int = 0,
    val packages: Map<String, FilteredJsonEntry> = emptyMap(),
)

@Serializable
private data class FilteredJsonEntry(
    val reason: String? = null,
    val name: String? = null,
    val targetSdk: Int? = null,
    val minTargetSdk: Int? = null,
)
