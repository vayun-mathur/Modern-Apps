package com.vayunmathur.openassistant.network

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.Urls
import com.vayunmathur.openassistant.domain.UrlCheck
import com.vayunmathur.openassistant.domain.WebPageExtractor
import com.vayunmathur.openassistant.domain.WebReadUrlPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI

/**
 * Wire contract for GET https://api.maproj.org/api/search and /api/search/news
 * (copied from web/data/WebSearch.kt shapes; openassistant must not depend on the web app).
 * Search calls /api/search (text) and /api/search/news (news); page reading calls
 * /api/search/read (see [webRead]). Every network call stays on first-party
 * `api.maproj.org`.
 */
@Serializable
data class WebSearchResponse(
    @SerialName("type") val kind: String = "text",
    val query: String = "",
    val text: List<WebSearchTextItem>? = null,
    val images: List<WebSearchImageItem>? = null,
    val news: List<WebSearchNewsItem>? = null,
    val error: String? = null,
)

/** One text result in a web-search response. */
@Serializable
data class WebSearchTextItem(
    val title: String = "",
    val url: String = "",
    val snippet: String = "",
)

/** One image result in a web-search response. */
@Serializable
data class WebSearchImageItem(
    val title: String = "",
    @SerialName("image_url") val imageUrl: String = "",
    val thumbnail: String = "",
    @SerialName("source_url") val sourceUrl: String = "",
)

/** One news result in a web-search response. */
@Serializable
data class WebSearchNewsItem(
    val title: String = "",
    val url: String = "",
    val snippet: String = "",
    val date: Long = 0L,
    val source: String = "",
)

/** Wire contract for GET https://api.maproj.org/api/search/read?url=... */
@Serializable
data class WebReadResponse(
    val url: String = "",
    val title: String = "",
    val text: String = "",
    val truncated: Boolean = false,
    val error: String? = null,
    val message: String? = null,
)

/** Raw HTTP response from `/api/search/read` for [AssistantWebTools.webRead]. */
data class ReadProxyResponse(
    val body: String,
    val status: Int = 200,
)

/** One stored search hit (host-side only; index is 1-based for the model). */
data class WebHit(
    val index: Int,
    val title: String,
    val url: String,
    val snippet: String,
    val domain: String,
)

/**
 * Web search + page reading. All READ tools.
 *
 * Search calls `GET https://api.maproj.org/api/search` (`type=text`) and
 * `GET https://api.maproj.org/api/search/news` (`kind="news"`) through
 * [NetworkClient]; page reading calls `GET https://api.maproj.org/api/search/read?url=...`
 * through [NetworkClient]. Every request stays on first-party `api.maproj.org`
 * under the OS-enforced `network_security_config.xml` (`TrustTier.FIRST_PARTY`).
 *
 * Transport seams for tests: [transport] fetches search URLs; [readTransport]
 * fetches `/api/search/read` proxy URLs. Neither hits the live network in tests.
 * Never throws to the model: failures come back as clean typed "Error: ..."
 * strings (no silent empty results).
 */
class AssistantWebTools(
    private val transport: suspend (url: String) -> String = { url -> defaultTransport(url) },
    private val readTransport: suspend (proxyUrl: String) -> ReadProxyResponse = { proxyUrl ->
        defaultReadTransport(proxyUrl)
    },
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    @Volatile private var lastSearch: SearchSnapshot = SearchSnapshot.EMPTY

    @Volatile private var lastDirectRead: DirectReadSnapshot? = null

    /** Snapshot for tests / host code. */
    fun lastResults(): List<WebHit> = lastSearch.hits

    /** 1-based citation index to exact URL map for resolving model-authored `source:N` links. */
    fun citationUrls(): Map<Int, String> {
        val hits = resolveHits()
        if (!hits.isNullOrEmpty()) {
            return hits.associate { it.index to it.url }
        }
        val read = lastDirectRead
        if (read != null && nowMillis() - read.atMillis <= EXPIRY_MILLIS) {
            return mapOf(1 to read.url)
        }
        return emptyMap()
    }

    suspend fun webSearch(
        query: String,
        count: Int = 5,
        kind: String = "text",
    ): String {
        val clamped = count.coerceIn(1, 10)
        val type = if (kind.equals("news", ignoreCase = true)) "news" else "text"
        val primary = fetchSearchHits(query, type)
        val primaryHits =
            when (primary) {
                is SearchFetchResult.Error -> return primary.message
                is SearchFetchResult.Ok -> primary.hits
            }
        val combined =
            if (type == "text" && primaryHits.size < SPARSE_TEXT_THRESHOLD) {
                val newsHits =
                    when (val fallback = fetchSearchHits(query, "news")) {
                        is SearchFetchResult.Ok -> fallback.hits
                        is SearchFetchResult.Error -> emptyList()
                    }
                mergeDeduplicatedHits(primaryHits, newsHits)
            } else {
                primaryHits
            }
        val hits =
            combined.take(clamped).mapIndexed { i, hit ->
                WebHit(i + 1, hit.title, hit.url, hit.snippet, domainOf(hit.url))
            }
        val snapshot = SearchSnapshot(hits, nowMillis(), query)
        lastSearch = snapshot
        sharedSearch = snapshot
        if (hits.isEmpty()) return "No results for \"$query\""
        return formatSearchResults(hits)
    }

    private data class RawHit(
        val title: String,
        val url: String,
        val snippet: String,
    )

    private sealed interface SearchFetchResult {
        data class Ok(
            val hits: List<RawHit>,
        ) : SearchFetchResult

        data class Error(
            val message: String,
        ) : SearchFetchResult
    }

    private suspend fun fetchSearchHits(
        query: String,
        type: String,
    ): SearchFetchResult {
        val body =
            if (type == "news") {
                val newsUrl =
                    Urls.appendQuery(
                        SEARCH_NEWS_URL,
                        mapOf(
                            "q" to query,
                            "safe_search" to "moderate",
                            "page" to "1",
                        ),
                    )
                try {
                    transport(newsUrl)
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    if (!isHttp404(expected)) {
                        return SearchFetchResult.Error(
                            "Error: search unavailable: ${expected.message ?: "network error"}",
                        )
                    }
                    // Graceful fallback to legacy /api/search?type=news when /api/search/news
                    // is not yet deployed on the server.
                    val legacyUrl =
                        Urls.appendQuery(
                            SEARCH_URL,
                            mapOf(
                                "q" to query,
                                "type" to "news",
                                "safe_search" to "moderate",
                                "page" to "1",
                            ),
                        )
                    try {
                        transport(legacyUrl)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (fallbackErr: Exception) {
                        return SearchFetchResult.Error(
                            "Error: search unavailable: ${fallbackErr.message ?: "network error"}",
                        )
                    }
                }
            } else {
                val url =
                    Urls.appendQuery(
                        SEARCH_URL,
                        mapOf(
                            "q" to query,
                            "type" to type,
                            "safe_search" to "moderate",
                            "page" to "1",
                        ),
                    )
                try {
                    transport(url)
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    return SearchFetchResult.Error(
                        "Error: search unavailable: ${expected.message ?: "network error"}",
                    )
                }
            }
        val response =
            try {
                json.decodeFromString<WebSearchResponse>(body)
            } catch (expected: Exception) {
                return SearchFetchResult.Error("Error: search unavailable: could not parse search response")
            }
        if (!response.error.isNullOrBlank()) {
            return SearchFetchResult.Error("Error: search unavailable: ${response.error}")
        }
        val hits =
            when (type) {
                "news" -> response.news.orEmpty().map { RawHit(it.title, it.url, it.snippet) }
                else -> response.text.orEmpty().map { RawHit(it.title, it.url, it.snippet) }
            }
        return SearchFetchResult.Ok(hits)
    }

    private fun isHttp404(error: Exception): Boolean =
        (error is HttpStatusException && error.status == 404) ||
            error.message?.contains("HTTP 404") == true

    private fun mergeDeduplicatedHits(
        primary: List<RawHit>,
        fallback: List<RawHit>,
    ): List<RawHit> {
        if (fallback.isEmpty()) return primary
        val seen = HashSet<String>(primary.size + fallback.size)
        val merged = ArrayList<RawHit>(primary.size + fallback.size)
        for (hit in primary) {
            val key = canonicalUrlKey(hit.url)
            if (key.isEmpty() || seen.add(key)) merged.add(hit)
        }
        for (hit in fallback) {
            val key = canonicalUrlKey(hit.url)
            if (key.isNotEmpty() && seen.add(key)) merged.add(hit)
        }
        return merged
    }

    private fun canonicalUrlKey(url: String): String = url.trim().trimEnd('/').lowercase()

    /**
     * Reads [url] through the first-party `/api/search/read` proxy: validates
     * [url] locally ([WebReadUrlPolicy]), fetches extracted JSON from
     * `api.maproj.org`, caches the extracted text, and pages by character
     * [offset].
     */
    suspend fun webRead(
        url: String,
        offset: Int = 0,
        citationIndex: Int? = null,
    ): String {
        val checked =
            when (val c = WebReadUrlPolicy.validate(url)) {
                is UrlCheck.Ok -> c.url
                is UrlCheck.Refused -> return "Error: could not read page: ${c.refusal.code}: ${c.refusal.message}"
            }
        val safeOffset = offset.coerceAtLeast(0)
        cachedPage(checked)?.let { entry ->
            val cachedLen = entry.page.text.length
            val exceedsCachedPrefix = entry.fullLength > cachedLen && safeOffset + MAX_READ_CHARS > cachedLen
            if (!exceedsCachedPrefix) {
                val (slice, sliceTruncated, sliceNext) = paginate(entry.page.text, safeOffset)
                val hasMoreBeyondCache = entry.fullLength > cachedLen && safeOffset + slice.length >= cachedLen
                val truncated = sliceTruncated || hasMoreBeyondCache || entry.serverTruncated
                val nextOffset = sliceNext ?: if (hasMoreBeyondCache) cachedLen else null
                val effectiveIndex = recordDirectReadIndex(entry.finalUrl, citationIndex)
                return formatReadResult(entry.page.title, entry.finalUrl, slice, truncated, nextOffset, effectiveIndex)
            }
        }
        val proxyUrl = Urls.appendQuery(SEARCH_READ_URL, mapOf("url" to checked))
        val fetched =
            try {
                readTransport(proxyUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                return "Error: could not read page: fetch_failed: ${expected.message ?: "network error"}"
            }
        if (fetched.status !in 200..299) {
            val structured = runCatching { json.decodeFromString<WebReadResponse>(fetched.body) }.getOrNull()
            val errCode = structured?.error?.takeIf { it.isNotBlank() }
            if (errCode != null) {
                val msg = structured.message?.takeIf { it.isNotBlank() } ?: "HTTP ${fetched.status}"
                return "Error: could not read page: $errCode: $msg"
            }
            return "Error: could not read page: fetch_failed: HTTP ${fetched.status}"
        }
        val parsed =
            try {
                json.decodeFromString<WebReadResponse>(fetched.body)
            } catch (expected: Exception) {
                return "Error: could not read page: fetch_failed: could not parse read response"
            }
        if (!parsed.error.isNullOrBlank()) {
            val msg = parsed.message?.takeIf { it.isNotBlank() } ?: parsed.error
            return "Error: could not read page: ${parsed.error}: $msg"
        }
        val finalUrl = parsed.url.ifBlank { checked }
        WebReadUrlPolicy.refusalFor(finalUrl)?.let {
            return "Error: could not read page: ${it.code}: ${it.message}"
        }
        val page = WebPageExtractor.ExtractedPage(parsed.title, parsed.text)
        storeCachedPage(checked, page, finalUrl, parsed.truncated)
        if (finalUrl != checked) storeCachedPage(finalUrl, page, finalUrl, parsed.truncated)
        val effectiveIndex = recordDirectReadIndex(finalUrl, citationIndex)
        val (slice, sliceTruncated, nextOffset) = paginate(page.text, safeOffset)
        val truncated = sliceTruncated || parsed.truncated
        return formatReadResult(page.title, finalUrl, slice, truncated, nextOffset, effectiveIndex)
    }

    private fun recordDirectReadIndex(
        finalUrl: String,
        citationIndex: Int?,
    ): Int? {
        if (citationIndex != null) return citationIndex
        val key = canonicalUrlKey(finalUrl)
        val matched = resolveHits()?.firstOrNull { canonicalUrlKey(it.url) == key }?.index
        if (matched != null) return matched
        lastDirectRead = DirectReadSnapshot(finalUrl, nowMillis())
        return null
    }

    private fun cachedPage(url: String): PageCache.Entry? = PageCache.get(url)

    private fun storeCachedPage(
        url: String,
        page: WebPageExtractor.ExtractedPage,
        finalUrl: String,
        serverTruncated: Boolean,
    ) {
        // Only the extract the model can actually page through is kept:
        // four 6000-char pages. Longer extracts record their fullLength so
        // requests past CACHE_TEXT_CHARS re-fetch on demand instead of stopping early.
        PageCache.put(
            url,
            PageCache.Entry(
                page = WebPageExtractor.ExtractedPage(page.title, page.text.take(CACHE_TEXT_CHARS)),
                fullLength = page.text.length,
                finalUrl = finalUrl,
                serverTruncated = serverTruncated,
            ),
        )
    }

    suspend fun webReadResult(
        index: Int,
        offset: Int = 0,
    ): String {
        val hits = resolveHits()
        if (hits == null) {
            return "Error: no recent search results - run web_search first"
        }
        val hit =
            hits.firstOrNull { it.index == index }
                ?: return "Error: no result at index $index in the last search"
        return webRead(hit.url, offset, citationIndex = index)
    }

    /** Formatted extraction for the ViewModel host-intercept (same caps as [webReadResult]). */
    suspend fun webReadResultText(index: Int): String = webReadResult(index)

    private fun resolveHits(): List<WebHit>? {
        val now = nowMillis()
        val local = lastSearch
        if (local.hits.isNotEmpty() && now - local.atMillis <= EXPIRY_MILLIS) return local.hits
        val shared = sharedSearch
        if (shared.hits.isNotEmpty() && now - shared.atMillis <= EXPIRY_MILLIS) {
            lastSearch = shared
            return shared.hits
        }
        return null
    }

    /** Endpoints, limits, and shared search state for [AssistantWebTools]. */
    companion object {
        const val SEARCH_URL = "https://api.maproj.org/api/search"
        const val SEARCH_NEWS_URL = "https://api.maproj.org/api/search/news"
        const val SEARCH_READ_URL = "https://api.maproj.org/api/search/read"
        const val EXPIRY_MILLIS: Long = 30 * 60_000L
        const val MAX_SEARCH_CHARS = 3000
        const val MAX_READ_CHARS = 6000

        /** Minimum `type=text` hits before supplementing with a `type=news` query. */
        const val SPARSE_TEXT_THRESHOLD = 3

        /** Compact sliding-window-visible hint appended to formatted search results. */
        const val SEARCH_RESULTS_HINT =
            "Use web_read_result(index=N) to read full text if snippets are insufficient. " +
                "Cite sources inline as [[1]](source:1), [[2]](source:2), etc. matching the result numbers above."

        /** Compact citation reminder appended to formatted page reads. */
        fun readResultHint(citationIndex: Int? = null): String {
            val number = citationIndex?.takeIf { it > 0 } ?: 1
            return "Cite inline as [[$number]](source:$number)."
        }

        /** Extracted text retained per cached page (four model pages). */
        const val CACHE_TEXT_CHARS = 4 * MAX_READ_CHARS

        /** Pages retained process-wide, shared by every conversation. */
        const val CACHE_MAX_PAGES = 4
        const val FETCH_TIMEOUT_MS = 10_000L

        private val json =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
            }

        private data class DirectReadSnapshot(
            val url: String,
            val atMillis: Long,
        )

        private data class SearchSnapshot(
            val hits: List<WebHit>,
            val atMillis: Long,
            val query: String,
        ) {
            companion object {
                val EMPTY = SearchSnapshot(emptyList(), 0L, "")
            }
        }

        // Process-wide mirror so a fresh AssistantWebTools in the ViewModel
        // (host web.read intercept) can resolve indices from the search the
        // InferenceService-side instance stored. Published as one immutable
        // snapshot so concurrent readers never pair hits with a stale timestamp.
        @Volatile private var sharedSearch: SearchSnapshot = SearchSnapshot.EMPTY

        /** Test hook: clears the process-wide mirror. */
        fun clearSharedForTest() {
            sharedSearch = SearchSnapshot.EMPTY
            PageCache.clear()
        }

        /** Cached page count, for tests. */
        fun cachedPageCount(): Int = PageCache.size()

        suspend fun defaultTransport(url: String): String {
            val response = NetworkClient.performRequest(url)
            if (!response.isSuccess) {
                throw HttpStatusException(response.status)
            }
            return response.body
        }

        /**
         * Fetches an extracted page through the first-party `/api/search/read`
         * proxy on `api.maproj.org` (OS `network_security_config.xml` pins
         * `api.maproj.org` to `TrustTier.FIRST_PARTY`).
         */
        suspend fun defaultReadTransport(proxyUrl: String): ReadProxyResponse {
            val response =
                NetworkClient.execute(
                    proxyUrl,
                    headers = mapOf("Accept" to "application/json"),
                    connectTimeoutMs = FETCH_TIMEOUT_MS,
                    readTimeoutMs = FETCH_TIMEOUT_MS,
                )
            return ReadProxyResponse(body = response.text, status = response.status)
        }

        fun domainOf(url: String): String =
            runCatching { URI(url).host.orEmpty().removePrefix("www.") }.getOrNull().orEmpty()

        /** One page of [text] from char [offset]: (slice, truncated, next_offset). Page = one shown cap. */
        fun paginate(
            text: String,
            offset: Int,
        ): Triple<String, Boolean, Int?> {
            val start = offset.coerceIn(0, text.length)
            val end = minOf(start + MAX_READ_CHARS, text.length)
            val truncated = end < text.length
            return Triple(text.substring(start, end), truncated, if (truncated) end else null)
        }

        /** Numbered, host-capped rendering of [hits] for the model, with a sliding-window hint footer. */
        fun formatSearchResults(hits: List<WebHit>): String {
            if (hits.isEmpty()) return ""
            val footer = "\n$SEARCH_RESULTS_HINT"
            val bodyBudget = (MAX_SEARCH_CHARS - footer.length).coerceAtLeast(0)
            val out = StringBuilder()
            for (hit in hits) {
                val line = "[${hit.index}] ${hit.title} — ${hit.domain}\nsource:${hit.index}\n${hit.snippet}\n"
                if (out.length + line.length > bodyBudget) break
                out.append(line)
            }
            val body = out.toString().trimEnd()
            if (body.isEmpty()) return ""
            return "$body$footer"
        }

        /** Host-capped page rendering; appends a truncation note and inline citation hint. */
        fun formatReadResult(
            title: String,
            url: String,
            text: String,
            truncated: Boolean,
            nextOffset: Int?,
            citationIndex: Int? = null,
        ): String {
            val capped = text.take(MAX_READ_CHARS)
            val header = listOf(title.takeIf { it.isNotBlank() }, url).mapNotNull { it }.joinToString("\n")
            val body = if (header.isBlank()) capped else "$header\n\n$capped"
            val note =
                when {
                    truncated && nextOffset != null -> "\n\n[truncated - continue with offset $nextOffset]"
                    truncated || text.length > MAX_READ_CHARS -> "\n\n[truncated]"
                    else -> ""
                }
            val hint = if (url.isNotBlank()) "\n${readResultHint(citationIndex)}" else ""
            return body + note + hint
        }
    }

    internal class HttpStatusException(
        val status: Int,
    ) : java.io.IOException("HTTP $status")

    /**
     * Process-wide LRU of extracted pages, shared by all conversations and
     * by the ViewModel host instance, so paging a result (offset 0, 6000, ...)
     * or re-reading it in a follow-up turn fetches once.
     * Bound: at most [CACHE_MAX_PAGES] pages, each at most [CACHE_TEXT_CHARS]
     * of extracted text.
     */
    internal object PageCache {
        data class Entry(
            val page: WebPageExtractor.ExtractedPage,
            val fullLength: Int,
            val finalUrl: String,
            val serverTruncated: Boolean = false,
        )

        private val entries =
            object : LinkedHashMap<String, Entry>(CACHE_MAX_PAGES, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
                    size > CACHE_MAX_PAGES
            }

        @Synchronized fun get(url: String): Entry? = entries[url]

        @Synchronized fun put(
            url: String,
            entry: Entry,
        ) {
            entries[url] = entry
        }

        @Synchronized fun clear() = entries.clear()

        @Synchronized fun size(): Int = entries.size
    }
}
