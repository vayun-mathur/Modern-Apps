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
 * Search stays server-backed via /api/search (text) and /api/search/news (news);
 * results are reshaped on device into the {title,url,snippet} hits the
 * tools consume. Page reading is fully on-device (see [webRead]).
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

/** A page fetched on device for [AssistantWebTools.webRead]. */
data class FetchedPage(
    val body: String,
    val contentType: String? = null,
    val finalUrl: String = "",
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
 * Search calls the server's GET /api/search directly (type=text, or
 * type=news for the news kind) through [NetworkClient] (FIRST_PARTY, inited
 * in MainActivity) and reshapes the text results on device. Read fetches
 * the page from the device and extracts readable text locally with
 * [WebPageExtractor]; arbitrary web hosts need system trust, so the page
 * fetch passes useSystemTrust per request while search keeps FIRST_PARTY.
 *
 * Transport seams for tests: [transport] fetches the search URL and returns
 * the body text; [pageTransport] fetches a page URL. Neither hits the live
 * network in tests. Never throws to the model: failures come back as clean
 * typed "Error: ..." strings (no silent empty results).
 */
class AssistantWebTools(
    private val transport: suspend (url: String) -> String = { url -> defaultTransport(url) },
    private val pageTransport: suspend (url: String) -> FetchedPage = { url -> defaultPageTransport(url) },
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
     * Reads [url] on device: validates it ([WebReadUrlPolicy]), fetches it
     * with size/timeout caps, then extracts and pages the readable text
     * locally. [offset] is a character offset into the extracted text.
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
                val truncated = sliceTruncated || hasMoreBeyondCache
                val nextOffset = sliceNext ?: if (hasMoreBeyondCache) cachedLen else null
                val effectiveIndex = recordDirectReadIndex(entry.finalUrl, citationIndex)
                return formatReadResult(entry.page.title, entry.finalUrl, slice, truncated, nextOffset, effectiveIndex)
            }
        }
        val fetched =
            try {
                pageTransport(checked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BlockedRedirectException) {
                return "Error: could not read page: ${e.refusal.code}: ${e.refusal.message}"
            } catch (expected: Exception) {
                return "Error: could not read page: fetch_failed: ${expected.message ?: "network error"}"
            }
        if (fetched.status !in 200..299) {
            return "Error: could not read page: fetch_failed: HTTP ${fetched.status}"
        }
        if (fetched.body.length > MAX_BODY_CHARS) {
            return "Error: could not read page: too_large: page is larger than the read limit"
        }
        val finalUrl = fetched.finalUrl.ifBlank { checked }
        // A redirect may have landed somewhere the policy refuses; recheck.
        WebReadUrlPolicy.refusalFor(finalUrl)?.let {
            return "Error: could not read page: ${it.code}: ${it.message}"
        }
        val kind = contentKind(fetched.contentType, fetched.body)
        val page =
            when (kind) {
                ContentKind.Unsupported ->
                    return "Error: could not read page: unsupported_content_type: " +
                        "only HTML and plain-text pages can be read"
                ContentKind.PlainText -> WebPageExtractor.extractPlainText(fetched.body)
                ContentKind.Html -> WebPageExtractor.extract(fetched.body)
            }
        storeCachedPage(checked, page, finalUrl)
        if (finalUrl != checked) storeCachedPage(finalUrl, page, finalUrl)
        val effectiveIndex = recordDirectReadIndex(finalUrl, citationIndex)
        val (slice, truncated, nextOffset) = paginate(page.text, safeOffset)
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

        /** Hard cap on the fetched page body we will extract from (chars). */
        const val MAX_BODY_CHARS = 2 * 1024 * 1024

        /** Extracted text retained per cached page (four model pages). */
        const val CACHE_TEXT_CHARS = 4 * MAX_READ_CHARS

        /** Pages retained process-wide, shared by every conversation. */
        const val CACHE_MAX_PAGES = 4
        const val FETCH_TIMEOUT_MS = 10_000L
        const val MAX_REDIRECTS = 5
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)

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
         * Fetches an arbitrary web page. useSystemTrust is required: the
         * page host is not a first-party host, so the narrow FIRST_PARTY
         * bundle (set in MainActivity for /api/search) cannot validate it.
         * Redirects are followed manually with [WebReadUrlPolicy] checked
         * BEFORE each hop so a 3xx redirect cannot reach localhost/LAN hosts.
         */
        suspend fun defaultPageTransport(url: String): FetchedPage =
            followValidatedRedirects(url) { hopUrl ->
                val response =
                    NetworkClient.execute(
                        hopUrl,
                        headers =
                            mapOf(
                                "User-Agent" to
                                    "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0",
                                "Accept" to "text/html,application/xhtml+xml,text/plain",
                                "Accept-Language" to "en-US,en;q=0.9",
                            ),
                        followRedirects = false,
                        connectTimeoutMs = FETCH_TIMEOUT_MS,
                        readTimeoutMs = FETCH_TIMEOUT_MS,
                        useSystemTrust = true,
                    )
                HopResponse(
                    body = response.text,
                    contentType = response.header("Content-Type"),
                    location = response.header("Location"),
                    url = response.url.ifBlank { hopUrl },
                    status = response.status,
                )
            }

        /** Follows up to [maxHops] 3xx redirects, validating every target BEFORE fetching it. */
        internal suspend fun followValidatedRedirects(
            initialUrl: String,
            maxHops: Int = MAX_REDIRECTS,
            singleHop: suspend (String) -> HopResponse,
        ): FetchedPage {
            var currentUrl = initialUrl
            for (hop in 0..maxHops) {
                val res = singleHop(currentUrl)
                val location = res.location?.trim()
                if (res.status !in REDIRECT_STATUSES || location.isNullOrEmpty()) {
                    return FetchedPage(
                        body = res.body,
                        contentType = res.contentType,
                        finalUrl = res.url.ifBlank { currentUrl },
                        status = res.status,
                    )
                }
                if (hop == maxHops) {
                    throw java.io.IOException("too many redirects")
                }
                val nextUrl =
                    try {
                        URI(currentUrl).resolve(location).toString()
                    } catch (expected: Exception) {
                        throw java.io.IOException("invalid redirect target: ${expected.message}")
                    }
                when (val check = WebReadUrlPolicy.validate(nextUrl)) {
                    is UrlCheck.Ok -> currentUrl = check.url
                    is UrlCheck.Refused -> throw BlockedRedirectException(check.refusal)
                }
            }
            throw java.io.IOException("too many redirects")
        }

        fun domainOf(url: String): String =
            runCatching { URI(url).host.orEmpty().removePrefix("www.") }.getOrNull().orEmpty()

        /** Coarse content classification from the response Content-Type (sniffing as fallback). */
        fun contentKind(
            contentType: String?,
            body: String,
        ): ContentKind {
            val ct =
                contentType
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase()
                    .orEmpty()
            return when (ct) {
                "text/html", "application/xhtml+xml" -> ContentKind.Html
                "text/plain" -> ContentKind.PlainText
                "" -> {
                    val head = body.trimStart().take(512).lowercase()
                    if (head.startsWith("<!doctype html") || head.startsWith("<html")) {
                        ContentKind.Html
                    } else {
                        ContentKind.PlainText
                    }
                }
                else -> ContentKind.Unsupported
            }
        }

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

    /**
     * Process-wide LRU of extracted pages, shared by all conversations and
     * by the ViewModel host instance, so paging a result (offset 0, 6000, ...)
     * or re-reading it in a follow-up turn fetches and extracts once.
     * Bound: at most [CACHE_MAX_PAGES] pages, each at most [CACHE_TEXT_CHARS]
     * of extracted text (titles excluded, negligible) - under 100 KB total,
     * never the raw HTML.
     */
    internal data class HopResponse(
        val body: String = "",
        val contentType: String? = null,
        val location: String? = null,
        val url: String = "",
        val status: Int = 200,
    )

    internal class HttpStatusException(
        val status: Int,
    ) : java.io.IOException("HTTP $status")

    internal class BlockedRedirectException(
        val refusal: com.vayunmathur.openassistant.domain.UrlRefusal,
    ) : java.io.IOException("${refusal.code}: ${refusal.message}")

    internal object PageCache {
        data class Entry(
            val page: WebPageExtractor.ExtractedPage,
            val fullLength: Int,
            val finalUrl: String,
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

    enum class ContentKind { Html, PlainText, Unsupported }
}
