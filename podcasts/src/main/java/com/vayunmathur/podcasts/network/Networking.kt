package com.vayunmathur.podcasts.network

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.StaticMirror
import com.vayunmathur.podcasts.domain.PlaybackDomain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/**
 * The podcasts app's single networking entry point.
 *
 * All Discover, Browse, Category, and combined Catalog/Feed sync traffic talks
 * exclusively to `https://static.maproj.org/podcasts/v1/` over `TrustBundle.FIRST_PARTY`
 * (initialized in `MainActivity.onCreateBeforeContent`). No third-party podcast
 * directory API is ever contacted.
 *
 * Optional user-entered private RSS URLs, external chapter JSON URLs, artwork, and
 * episode audio downloads route through [NetworkClient] with no identifying headers.
 */
object Networking {
    /** Static R2 prefix for the first-party combined podcast dataset. */
    const val STATIC_BASE = "${StaticMirror.BASE}/podcasts/v1"

    /** Full catalog snapshot (categories + shows). */
    const val CATALOG_URL = "$STATIC_BASE/catalog.json"

    /** Standalone categories snapshot. */
    const val CATEGORIES_URL = "$STATIC_BASE/categories.json"

    /** Combined latest episodes index across catalog shows. */
    const val LATEST_URL = "$STATIC_BASE/latest.json"

    /** Per-show feed snapshot URL on `static.maproj.org`. */
    fun feedJsonUrl(catalogId: String): String {
        val safeId = catalogId.trim().replace(UNSAFE_ID_CHARS, "")
        return "$STATIC_BASE/feeds/$safeId.json"
    }

    /** Result of a conditional GET for the first-party podcast catalog. */
    sealed interface CatalogFetchResult {
        /** Server returned `304 Not Modified`; cached DB catalog is already current. */
        data class NotModified(
            val etag: String?,
            val lastModified: String?,
        ) : CatalogFetchResult

        /** Fresh `2xx` catalog JSON payload with HTTP validators. */
        data class Modified(
            val json: String,
            val etag: String?,
            val lastModified: String?,
        ) : CatalogFetchResult

        /** Static catalog is unreachable or not published yet; keep local data visible. */
        data object Unavailable : CatalogFetchResult
    }

    /** Conditional GET for `https://static.maproj.org/podcasts/v1/catalog.json` (`TrustBundle.FIRST_PARTY`). */
    suspend fun fetchCatalogConditional(
        ifNoneMatch: String? = null,
        ifModifiedSince: String? = null,
    ): CatalogFetchResult =
        when (
            val result =
                StaticMirror.getStaticIfChanged(
                    staticUrl = CATALOG_URL,
                    ifNoneMatch = ifNoneMatch,
                    ifModifiedSince = ifModifiedSince,
                )
        ) {
            is StaticMirror.ConditionalResult.NotModified ->
                CatalogFetchResult.NotModified(result.etag, result.lastModified)
            is StaticMirror.ConditionalResult.Modified ->
                CatalogFetchResult.Modified(
                    json = result.response.text,
                    etag = result.response.etag,
                    lastModified = result.response.lastModified,
                )
            StaticMirror.ConditionalResult.Unavailable -> CatalogFetchResult.Unavailable
        }

    /** Fetches `https://static.maproj.org/podcasts/v1/feeds/{catalogId}.json` (`TrustBundle.FIRST_PARTY`). */
    suspend fun fetchServerFeedJson(catalogId: String): String? = StaticMirror.getStatic(feedJsonUrl(catalogId))?.text

    /** Fetches `https://static.maproj.org/podcasts/v1/latest.json` (`TrustBundle.FIRST_PARTY`). */
    suspend fun fetchServerLatestJson(): String? = StaticMirror.getStatic(LATEST_URL)?.text

    /**
     * Fetches an explicitly user-entered private RSS/Atom feed URL.
     * Throws [IOException] on invalid URL or non-2xx status.
     */
    suspend fun fetchPrivateRss(url: String): String = fetchTextUrl(url, ACCEPT_RSS)

    /** Fetches a Podcasting 2.0 JSON Chapters document from [url]; returns null on failure. */
    suspend fun fetchChaptersJson(url: String): String? =
        try {
            fetchTextUrl(url, ACCEPT_JSON)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        }

    /** Fetches artwork image bytes for `:library:image`'s `HttpImageFetcher`. */
    suspend fun fetchImageBytes(url: String): ByteArray {
        val trimmed = requireHttpUrl(url)
        val resp =
            NetworkClient.execute(
                url = trimmed,
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
                useSystemTrust = !isFirstPartyUrl(trimmed),
            )
        if (!resp.isSuccess) throw IOException("HTTP ${resp.status} for artwork")
        return resp.bytes
    }

    /**
     * Streams an episode audio file from [url] to [destFile] via a `.part` staging file.
     * Reports progress `0..100` to [onProgress]. Returns total bytes written.
     */
    suspend fun downloadAudioToFile(
        url: String,
        destFile: File,
        onProgress: suspend (Int) -> Unit,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): Long {
        val trimmed = requireHttpUrl(url)
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        var totalWritten = 0L
        var lastPercent = -1
        var succeeded = false
        try {
            destFile.parentFile?.mkdirs()
            val response =
                NetworkClient.stream(
                    url = trimmed,
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = DOWNLOAD_READ_TIMEOUT_MS,
                    useSystemTrust = !isFirstPartyUrl(trimmed),
                ) { stream, simple ->
                    if (simple.isSuccess && stream != null) {
                        val totalBytes = simple.contentLength ?: -1L
                        totalWritten =
                            writeStreamToFile(stream, partFile, totalBytes, ioDispatcher) { pct ->
                                if (pct != lastPercent) {
                                    lastPercent = pct
                                    onProgress(pct)
                                }
                            }
                    }
                }
            if (!response.isSuccess) throw IOException("HTTP ${response.status} downloading audio")
            commitStagedFile(partFile, destFile, ioDispatcher)
            succeeded = true
            onProgress(MAX_PERCENT)
            return totalWritten
        } finally {
            if (!succeeded) partFile.delete()
        }
    }

    private suspend fun writeStreamToFile(
        stream: com.vayunmathur.library.network.NetworkDataStream,
        partFile: File,
        totalBytes: Long,
        ioDispatcher: CoroutineDispatcher,
        onPercent: suspend (Int) -> Unit,
    ): Long {
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var written = 0L
        withContext(ioDispatcher) {
            FileOutputStream(partFile).use { out ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    written += read
                    if (totalBytes > 0L) {
                        val pct = ((written * MAX_PERCENT) / totalBytes).toInt().coerceIn(0, MAX_PERCENT - 1)
                        onPercent(pct)
                    }
                }
                out.flush()
            }
        }
        return written
    }

    private suspend fun commitStagedFile(
        partFile: File,
        destFile: File,
        ioDispatcher: CoroutineDispatcher,
    ) {
        withContext(ioDispatcher) {
            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
        }
    }

    private suspend fun fetchTextUrl(
        url: String,
        accept: String,
    ): String {
        val trimmed = requireHttpUrl(url)
        val resp =
            NetworkClient.execute(
                url = trimmed,
                headers = mapOf("Accept" to accept),
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
                useSystemTrust = !isFirstPartyUrl(trimmed),
            )
        if (!resp.isSuccess) throw IOException("HTTP ${resp.status} for $trimmed")
        return resp.text
    }

    private fun requireHttpUrl(url: String): String {
        val trimmed = url.trim()
        if (!PlaybackDomain.isHttpUrl(trimmed)) {
            throw IOException("Unsupported or malformed URL")
        }
        return trimmed
    }

    private fun isFirstPartyUrl(url: String): Boolean {
        val host =
            url
                .substringAfter("://", "")
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore(':')
                .lowercase(Locale.US)
        return host == FIRST_PARTY_STATIC_HOST || host == FIRST_PARTY_API_HOST
    }

    private val UNSAFE_ID_CHARS = Regex("""[^A-Za-z0-9._-]""")
    private const val FIRST_PARTY_STATIC_HOST = "static.maproj.org"
    private const val FIRST_PARTY_API_HOST = "api.maproj.org"
    private const val ACCEPT_RSS =
        "application/rss+xml, application/atom+xml, application/xml, text/xml;q=0.9, */*;q=0.5"
    private const val ACCEPT_JSON = "application/json+chapters, application/json;q=0.9, */*;q=0.5"
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 20_000L
    private const val DOWNLOAD_READ_TIMEOUT_MS = 30_000L
    private const val STREAM_BUFFER_BYTES = 32 * 1024
    private const val MAX_PERCENT = 100
}
