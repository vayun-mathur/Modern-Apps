package com.vayunmathur.appstore.data.play

import android.content.Context
import android.os.Build
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.PlayStoreLinks
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.RawResponse
import com.vayunmathur.library.network.RetryAfter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.net.ssl.SSLSocketFactory

/**
 * Summary card for one proprietary/Play listing returned by
 * `static.maproj.org/play/v1/charts.json` or `/api/play/search`.
 */
@Serializable
data class PlayAppSummary(
    val packageName: String,
    val title: String = "",
    val developer: String = "",
    val summary: String = "",
    val versionCode: Long = 0L,
    val versionName: String = "",
    val sizeBytes: Long = 0L,
    val iconUrl: String? = null,
    val rating: Float? = null,
    val installs: Long = 0L,
    val isFree: Boolean = true,
    val inProprietaryRepo: Boolean = false,
    val categories: List<String> = emptyList(),
)

/** One chart cluster returned by `GET https://static.maproj.org/play/v1/charts.json`. */
@Serializable
data class PlayChartCluster(
    val id: String = "",
    val title: String = "",
    val apps: List<PlayAppSummary> = emptyList(),
)

/** Response envelope for `GET https://static.maproj.org/play/v1/charts.json`. */
@Serializable
data class PlayChartsResponse(
    val clusters: List<PlayChartCluster> = emptyList(),
)

/** Response envelope for `GET /api/play/search`. */
@Serializable
data class PlaySearchResponse(
    val apps: List<PlayAppSummary> = emptyList(),
)

/** Full listing detail returned by `GET /api/play/details/<pkg>`. */
@Serializable
data class PlayAppDetailsResponse(
    val packageName: String,
    val title: String = "",
    val developer: String = "",
    val summary: String = "",
    val description: String = "",
    val whatsNew: String? = null,
    val versionCode: Long = 0L,
    val versionName: String = "",
    val sizeBytes: Long = 0L,
    val iconUrl: String? = null,
    val screenshots: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
    val rating: Float? = null,
    val installs: Long = 0L,
    val isFree: Boolean = true,
    val inProprietaryRepo: Boolean = false,
)

/** Request body for `POST /api/play/updates`. */
@Serializable
data class PlayUpdatesRequest(
    val packages: List<String>,
)

/** One package entry returned by `POST /api/play/updates`. */
@Serializable
data class PlayUpdateEntry(
    val packageName: String,
    val versionCode: Long = 0L,
    val versionName: String = "",
    val title: String = "",
    val iconUrl: String? = null,
    val sizeBytes: Long = 0L,
)

/** Response envelope for `POST /api/play/updates`. */
@Serializable
data class PlayUpdatesResponse(
    val updates: List<PlayUpdateEntry> = emptyList(),
)

/** Request body for `POST /api/play/download/<pkg>`. */
@Serializable
data class PlayDownloadRequest(
    val abi: String,
    val locale: String,
)

/** One downloadable APK (base or config split) returned by `POST /api/play/download/<pkg>`. */
@Serializable
data class PlayDownloadFile(
    val name: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
)

/** Response envelope for `POST /api/play/download/<pkg>`. */
@Serializable
data class PlayDownloadResponse(
    val packageName: String,
    val versionCode: Long = 0L,
    val versionName: String = "",
    val cached: Boolean = false,
    val files: List<PlayDownloadFile> = emptyList(),
)

/** A titled cluster of mapped [UnifiedApp] listings for the home screen. */
data class PlayCluster(
    val id: String,
    val title: String,
    val apps: List<UnifiedApp>,
)

/**
 * Typed HTTP failure returned by first-party Play endpoints (`static.maproj.org/play/v1/`
 * and `api.maproj.org/api/play/`), carrying any parsed `Retry-After` delay and a
 * human-readable message safe to show directly in the UI.
 */
class ServerPlayException(
    val statusCode: Int,
    val retryAfterMs: Long = 0L,
    override val message: String,
) : IOException(message)

/**
 * First-party Play client over [NetworkClient] with Android OS-enforced
 * `network_security_config.xml` CA pinning (`TrustTier.FIRST_PARTY`):
 * - `GET https://static.maproj.org/play/v1/charts.json` (static Cloudflare R2 charts, no origin fallback)
 * - `https://api.maproj.org/api/play/` (`search`, `details`, `updates`, `download`)
 *
 * Replaces all direct third-party dispenser traffic from the device: the server handles
 * catalog discovery, update checks, and on-demand APK caching into `static.maproj.org/proprietary/repo`.
 */
open class ServerPlayClient(
    @Suppress("UNUSED_PARAMETER")
    context: Context? = null,
    baseUrl: String = DEFAULT_BASE_URL,
    staticBaseUrl: String = DEFAULT_STATIC_BASE_URL,
    private val sslSocketFactoryOverride: SSLSocketFactory? = null,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val normalizedBaseUrl: String = baseUrl.trimEnd('/')
    private val normalizedStaticBaseUrl: String = staticBaseUrl.trimEnd('/')

    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

    /** `GET https://static.maproj.org/play/v1/charts.json` */
    open suspend fun charts(): PlayChartsResponse =
        withContext(Dispatchers.IO) {
            val response = execute("GET", "$normalizedStaticBaseUrl/play/v1/charts.json")
            requireSuccess(response)
            decodeJson(response.text)
        }

    /** `GET /api/play/search?q=<urlenc>&limit=<limit>` */
    open suspend fun search(
        query: String,
        limit: Int = DEFAULT_SEARCH_LIMIT,
    ): PlaySearchResponse =
        withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
            val url = "$normalizedBaseUrl/api/play/search?q=$encoded&limit=$limit"
            val response = execute("GET", url)
            requireSuccess(response)
            decodeJson(response.text)
        }

    /** `GET /api/play/details/<pkg>` — returns null on HTTP 404. */
    open suspend fun details(packageName: String): PlayAppDetailsResponse? =
        withContext(Dispatchers.IO) {
            val encodedPkg = encodePathSegment(packageName)
            val response = execute("GET", "$normalizedBaseUrl/api/play/details/$encodedPkg")
            if (response.status == HTTP_NOT_FOUND) return@withContext null
            requireSuccess(response)
            decodeJson(response.text)
        }

    /** `POST /api/play/updates` (`{"packages": [...]}`) */
    open suspend fun updates(packages: List<String>): PlayUpdatesResponse =
        withContext(Dispatchers.IO) {
            if (packages.isEmpty()) return@withContext PlayUpdatesResponse(emptyList())
            val body = json.encodeToString(PlayUpdatesRequest(packages))
            val response =
                execute(
                    method = "POST",
                    url = "$normalizedBaseUrl/api/play/updates",
                    headers = JSON_HEADERS,
                    body = body,
                )
            requireSuccess(response)
            decodeJson(response.text)
        }

    /** `POST /api/play/download/<pkg>` (`{"abi": "...", "locale": "..."}`) */
    open suspend fun requestDownload(
        packageName: String,
        abi: String = defaultAbi(),
        locale: String = defaultLocale(),
    ): PlayDownloadResponse =
        withContext(Dispatchers.IO) {
            val encodedPkg = encodePathSegment(packageName)
            val body = json.encodeToString(PlayDownloadRequest(abi = abi, locale = locale))
            val response =
                execute(
                    method = "POST",
                    url = "$normalizedBaseUrl/api/play/download/$encodedPkg",
                    headers = JSON_HEADERS,
                    body = body,
                    readTimeoutMs = DOWNLOAD_REQUEST_TIMEOUT_MS,
                )
            requireSuccess(response)
            decodeJson(response.text)
        }

    private suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String> = ACCEPT_JSON_HEADERS,
        body: String? = null,
        readTimeoutMs: Long = READ_TIMEOUT_MS,
    ): RawResponse {
        val factory =
            if (url.startsWith("https://", ignoreCase = true)) {
                sslSocketFactoryOverride
            } else {
                null
            }
        return NetworkClient.execute(
            url = url,
            method = method,
            headers = headers,
            body = body,
            connectTimeoutMs = CONNECT_TIMEOUT_MS,
            readTimeoutMs = readTimeoutMs,
            sslSocketFactory = factory,
            useSystemTrust = false,
            maxBodyBytes = MAX_RESPONSE_BYTES,
        )
    }

    private fun requireSuccess(response: RawResponse) {
        if (response.isSuccess) return
        val retryAfterMs = RetryAfter.parseMs(response.header("Retry-After"), nowMillis())
        val message = formatErrorMessage(response.status, retryAfterMs)
        throw ServerPlayException(
            statusCode = response.status,
            retryAfterMs = retryAfterMs,
            message = message,
        )
    }

    private inline fun <reified T> decodeJson(payload: String): T =
        try {
            json.decodeFromString<T>(payload)
        } catch (expected: SerializationException) {
            throw IOException("Invalid response from server", expected)
        } catch (expected: IllegalArgumentException) {
            throw IOException("Invalid response from server", expected)
        }

    /** Constants, error formatting, and device defaults for [ServerPlayClient]. */
    companion object {
        const val DEFAULT_BASE_URL = "https://api.maproj.org"
        const val DEFAULT_STATIC_BASE_URL = "https://static.maproj.org"
        const val DEFAULT_SEARCH_LIMIT = 30

        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val HTTP_SERVICE_UNAVAILABLE = 503
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val READ_TIMEOUT_MS = 30_000L
        private const val DOWNLOAD_REQUEST_TIMEOUT_MS = 120_000L
        private const val MAX_RESPONSE_BYTES = 8L * 1024L * 1024L
        private const val MILLIS_PER_SECOND = 1_000L

        private val ACCEPT_JSON_HEADERS = mapOf("Accept" to "application/json")
        private val JSON_HEADERS =
            mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/json",
            )

        internal fun encodePathSegment(segment: String): String =
            URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")

        internal fun defaultAbi(): String =
            runCatching { Build.SUPPORTED_ABIS?.firstOrNull()?.takeIf { it.isNotBlank() } }
                .getOrNull()
                ?: "arm64-v8a"

        internal fun defaultLocale(): String = Locale.getDefault().language.takeIf { it.isNotBlank() } ?: "en"

        internal fun formatErrorMessage(
            statusCode: Int,
            retryAfterMs: Long,
        ): String {
            val seconds =
                if (retryAfterMs > 0L) {
                    (retryAfterMs + MILLIS_PER_SECOND - 1L) / MILLIS_PER_SECOND
                } else {
                    0L
                }
            return when (statusCode) {
                HTTP_TOO_MANY_REQUESTS ->
                    if (seconds > 0L) {
                        "rate limited — try again in ${seconds}s"
                    } else {
                        "too many requests — try again shortly"
                    }
                HTTP_SERVICE_UNAVAILABLE ->
                    if (seconds > 0L) {
                        "temporarily unavailable — try again in ${seconds}s"
                    } else {
                        "temporarily unavailable — try again shortly"
                    }
                HTTP_NOT_FOUND -> "app not found on server"
                else -> "server returned HTTP $statusCode"
            }
        }
    }
}

/**
 * Maps a summary card returned by `static.maproj.org/play/v1/charts.json` or
 * `/api/play/search` to [UnifiedApp].
 */
internal fun PlayAppSummary.toUnifiedApp(): UnifiedApp =
    UnifiedApp(
        packageName = packageName,
        source = AppSource.PROPRIETARY,
        name = title.takeIf { it.isNotBlank() } ?: packageName,
        summary = summary,
        description = summary,
        iconUrl = iconUrl?.takeIf { it.isNotBlank() },
        author = developer.takeIf { it.isNotBlank() },
        categories = categories.filter { it.isNotBlank() },
        versionName = versionName.takeIf { it.isNotBlank() },
        versionCode = versionCode,
        sizeBytes = sizeBytes,
        apkUrl = null,
        website = PlayStoreLinks.playStoreUrl(packageName),
        isFree = isFree,
        rating = rating?.takeIf { it > 0f },
        installs = installs,
        isExpandedProprietary = !inProprietaryRepo,
    )

/** Maps a full listing returned by `/api/play/details/<pkg>` to [UnifiedApp]. */
internal fun PlayAppDetailsResponse.toUnifiedApp(): UnifiedApp =
    UnifiedApp(
        packageName = packageName,
        source = AppSource.PROPRIETARY,
        name = title.takeIf { it.isNotBlank() } ?: packageName,
        summary = summary,
        description = description.takeIf { it.isNotBlank() } ?: summary,
        iconUrl = iconUrl?.takeIf { it.isNotBlank() },
        author = developer.takeIf { it.isNotBlank() },
        categories = categories.filter { it.isNotBlank() },
        versionName = versionName.takeIf { it.isNotBlank() },
        versionCode = versionCode,
        sizeBytes = sizeBytes,
        apkUrl = null,
        website = PlayStoreLinks.playStoreUrl(packageName),
        whatsNew = whatsNew?.takeIf { it.isNotBlank() },
        isFree = isFree,
        screenshots = screenshots.filter { it.isNotBlank() },
        rating = rating?.takeIf { it > 0f },
        installs = installs,
        permissions = permissions.filter { it.isNotBlank() },
        isExpandedProprietary = !inProprietaryRepo,
    )

/** Maps one update entry returned by `/api/play/updates` to [UnifiedApp]. */
internal fun PlayUpdateEntry.toUnifiedApp(): UnifiedApp =
    UnifiedApp(
        packageName = packageName,
        source = AppSource.PROPRIETARY,
        name = title.takeIf { it.isNotBlank() } ?: packageName,
        iconUrl = iconUrl?.takeIf { it.isNotBlank() },
        versionName = versionName.takeIf { it.isNotBlank() },
        versionCode = versionCode,
        sizeBytes = sizeBytes,
        apkUrl = null,
        website = PlayStoreLinks.playStoreUrl(packageName),
        isExpandedProprietary = true,
    )
