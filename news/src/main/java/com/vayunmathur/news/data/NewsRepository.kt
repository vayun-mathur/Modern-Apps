package com.vayunmathur.news.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.news.domain.ArticleExtractor
import com.vayunmathur.news.domain.BinaryFeedParser
import com.vayunmathur.news.domain.DeviceLanguages
import com.vayunmathur.news.domain.ExtractedArticle
import com.vayunmathur.news.domain.FeedArticle
import com.vayunmathur.news.domain.FeedMerger
import com.vayunmathur.news.domain.NewsSource
import com.vayunmathur.news.domain.ServerFeedParser
import com.vayunmathur.news.domain.SitemapParser
import com.vayunmathur.news.network.Networking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * Owns the Room cache and all feed/article fetching. The [fetch] seam
 * defaults to [Networking] and is replaced by a fake in unit tests, so
 * no test touches the network; the server feed goes through the
 * [serverFeedFetch] seam (defaults to [Networking.fetchServerFeedText]:
 * the R2 static copy only — there is no origin news endpoint). Bodies
 * are extracted on device only.
 *
 * Refresh topology (fixed 2026-11-23, was the ANR / "stuck feed" bug):
 * sources fetch in parallel, each on [feedDispatcher] (never Main —
 * parsing a ~996-URL sitemap on Main burned 22s CPU in regex and
 * ANR'd), each bounded by [sourceTimeoutMs], and each source's
 * articles are upserted to Room the moment that source lands. The
 * feed is the Room flow, so cached/partial articles are visible
 * immediately; one hanging or failing source can neither block the
 * others' publication nor hold the refresh open past its timeout.
 */
class NewsRepository internal constructor(
    context: Context,
    private val fetch: suspend (String) -> String,
    private val feedDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val sourceTimeoutMs: Long = SOURCE_TIMEOUT_MS,
    private val serverFeedFetch: suspend () -> String = { Networking.fetchServerFeedText() },
    private val prefs: NewsPrefs? = null,
    private val serverFeedBinFetch: suspend () -> ByteArray = { throw IOException("binary feed unavailable") },
    private val serverFeedBinConditionalFetch: (
        suspend (ifNoneMatch: String?, ifModifiedSince: String?) -> Networking.BinaryFeedFetch
    )? = null,
) : RoomRepository<NewsDatabase>(context, NewsDatabase::class, DB_NAME) {
    constructor(context: Context) : this(
        context,
        Networking::fetchText,
        prefs = NewsPrefs(context),
        serverFeedBinFetch = Networking::fetchServerFeedBytes,
        serverFeedBinConditionalFetch = Networking::fetchServerFeedBytesConditional,
    )

    /** Validators of the feed this process already merged (cold-start persistence is [prefs]). */
    @Volatile private var mergedFeedMeta: ServerFeedCacheMeta? = null

    private val _feedRevision = MutableStateFlow(0L)

    /**
     * Monotonic counter incremented once whenever [publish] or streaming binary
     * ingestion commits changed article rows to Room (never incremented by
     * bookmark toggles, so bookmarking does not reload the whole feed).
     */
    val feedRevision: StateFlow<Long> = _feedRevision.asStateFlow()

    private val dao get() = db.newsDao()
    private val json = Json { ignoreUnknownKeys = true }

    val articles: Flow<List<CachedArticle>> get() = dao.observeArticles()
    val bookmarked: Flow<List<CachedArticle>> get() = dao.observeBookmarked()
    val bookmarkedUrls: Flow<Set<String>> get() = dao.observeBookmarkedUrls().map { it.toHashSet() }

    /** Fast bounded newest-first snapshot for Phase-1 cold-start rendering. */
    suspend fun recentArticlesSnapshot(limit: Int): List<CachedArticle> = dao.recentArticles(limit)

    /** One-shot newest-first snapshot of the full article corpus. */
    suspend fun allArticlesSnapshot(): List<CachedArticle> = dao.allArticlesOrdered()

    suspend fun isBookmarked(url: String): Boolean = dao.article(url)?.bookmarked == true

    suspend fun setBookmarked(
        url: String,
        bookmarked: Boolean,
    ) = dao.setBookmarked(url, bookmarked)

    /**
     * Primary path: one fetch of the server feed (its R2 static copy
     * only — see [Networking.fetchServerFeedText]), merged into
     * Room exactly like a crawl result. Every source the server carries
     * is always included — there is no client-side enabled-source
     * filter; categories and search are the filters. [sources] only
     * drives the fallback crawl.
     *
     * Fallback decision: if the server fetch throws, times out, or
     * parses to zero articles, refresh falls back to the on-device
     * per-source sitemap/RSS crawl of [sources]
     * ([refreshFromSources]). The cached Room feed stays visible
     * throughout either way. Returns failed source names from whichever
     * path ran; a successful server fetch (or a fully successful
     * fallback) returns an empty list.
     */
    suspend fun refresh(sources: List<NewsSource>): List<String> = refresh { sources }

    /**
     * Lazy-fallback overload of [refresh]: [fallbackSources] is invoked
     * off-main only if the server feed is unavailable, avoiding eager
     * catalog decompression on startup when the server feed succeeds or
     * returns `304 Not Modified`.
     */
    suspend fun refresh(fallbackSources: () -> List<NewsSource>): List<String> =
        refresh(
            allowedLanguages = emptySet(),
            onFreshFeedParsed = null,
            fallbackSources = fallbackSources,
        )

    /**
     * Language-scoped, UI-streaming overload of [refresh]:
     * - When [allowedLanguages] is non-empty, articles in non-device languages
     *   are filtered out during streaming ingest so Room/SQLCipher only writes
     *   the ~20% of articles the device can actually show. The ingested language
     *   set is persisted in [ServerFeedCacheMeta.languages] so adding a device
     *   language automatically re-ingests on the next open.
     * - When [onFreshFeedParsed] is supplied, freshly parsed server articles
     *   are delivered to the caller immediately after parsing — before Room
     *   finishes writing — so a cold/empty launch renders in ~1 s instead of
     *   waiting for SQLCipher persistence.
     */
    suspend fun refresh(
        allowedLanguages: Set<String>,
        onFreshFeedParsed: (suspend (List<FeedArticle>) -> Unit)? = null,
        fallbackSources: () -> List<NewsSource>,
    ): List<String> {
        val langKey = canonicalLanguagesKey(allowedLanguages)
        val serverFeed = fetchServerFeed(allowedLanguages, langKey, onFreshFeedParsed)
        if (serverFeed != null) {
            val meta =
                ServerFeedCacheMeta(
                    stamp = serverFeed.stamp,
                    etag = serverFeed.etag,
                    lastModified = serverFeed.lastModified,
                    languages = langKey,
                )
            if (serverFeed.unchanged) {
                rememberFeedCacheMeta(meta)
                Log.dev(TAG, "refresh server feed unchanged stamp=${serverFeed.stamp}; skipping merge")
                return emptyList()
            }
            if (serverFeed.alreadyPublished) {
                if (serverFeed.publishedCount > 0) rememberFeedCacheMeta(meta)
                Log.dev(TAG, "refresh server feed streamed articles=${serverFeed.publishedCount}")
                return emptyList()
            }
            // No article-count cap anywhere: the whole published
            // feed enters Room and nothing is pruned by count.
            val capped =
                withContext(feedDispatcher) {
                    if (serverFeed.articles.isNotEmpty()) {
                        onFreshFeedParsed?.invoke(serverFeed.articles)
                        publish(serverFeed.articles)
                    }
                    serverFeed.articles
                }
            if (capped.isNotEmpty()) rememberFeedCacheMeta(meta)
            Log.dev(TAG, "refresh server feed landed articles=${capped.size}")
            return emptyList()
        }
        Log.dev(TAG, "refresh server feed unavailable; falling back to on-device source crawl")
        val sources = withContext(feedDispatcher) { fallbackSources() }
        return refreshFromSources(sources)
    }

    /** A fetched server feed: parsed [articles], streamed publish count, or [unchanged] on 304 / matching stamp. */
    private class ServerFeed(
        val articles: List<FeedArticle>,
        val stamp: String?,
        val unchanged: Boolean,
        val etag: String? = null,
        val lastModified: String? = null,
        val alreadyPublished: Boolean = false,
        val publishedCount: Int = articles.size,
    )

    private class MalformedBinaryFeedException : Exception()

    private suspend fun rememberFeedCacheMeta(meta: ServerFeedCacheMeta) {
        if (meta.isEmpty) {
            if (mergedFeedMeta != null) {
                mergedFeedMeta = null
                writePersistedFeedCacheMeta(meta)
            }
            return
        }
        if (mergedFeedMeta == meta) return
        mergedFeedMeta = meta
        writePersistedFeedCacheMeta(meta)
    }

    private suspend fun loadCachedFeedMetaIfDbPopulated(langKey: String?): ServerFeedCacheMeta? {
        if (!dao.hasAnyArticle()) {
            mergedFeedMeta = null
            val persisted = readPersistedFeedCacheMeta()
            if (persisted != null && !persisted.isEmpty) {
                writePersistedFeedCacheMeta(ServerFeedCacheMeta())
            }
            return null
        }
        val candidate =
            mergedFeedMeta
                ?: readPersistedFeedCacheMeta()?.takeIf { !it.isEmpty }?.also { mergedFeedMeta = it }
                ?: return null
        // If the cached snapshot was ingested for a different language set
        // (e.g. user added a language in Settings), bypass validators so the
        // new language's articles are ingested from the server feed.
        if (candidate.languages != null && candidate.languages != langKey) {
            return null
        }
        return candidate
    }

    private suspend fun readPersistedFeedCacheMeta(): ServerFeedCacheMeta? =
        try {
            prefs?.serverFeedCacheMeta?.first()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.dev(TAG, "failed to read server feed cache metadata", e)
            null
        }

    private suspend fun writePersistedFeedCacheMeta(meta: ServerFeedCacheMeta) {
        try {
            prefs?.setServerFeedCacheMeta(meta)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.dev(TAG, "failed to persist server feed cache metadata", e)
        }
    }

    /**
     * Server feed, or null on transport failure / timeout / empty parse.
     * Sends conditional-GET validators (`ETag` / `Last-Modified`) when
     * Room already holds cached articles so an unchanged feed resolves as
     * `304 Not Modified` with zero body transfer; if a `200` still carries
     * the last-merged `generated_at` stamp, parsing and Room re-publish
     * are skipped.
     */
    private suspend fun fetchServerFeed(
        allowedLanguages: Set<String>,
        langKey: String?,
        onFreshFeedParsed: (suspend (List<FeedArticle>) -> Unit)?,
    ): ServerFeed? {
        val cachedMeta = loadCachedFeedMetaIfDbPopulated(langKey)
        return fetchServerFeedBinary(cachedMeta, allowedLanguages, onFreshFeedParsed)
            ?: fetchServerFeedJson(cachedMeta, allowedLanguages)
    }

    /**
     * Preferred path: the compact binary feed. Null on any failure
     * (transport, timeout, unparseable, empty), so the JSON path runs.
     */
    private suspend fun fetchServerFeedBinary(
        cachedMeta: ServerFeedCacheMeta?,
        allowedLanguages: Set<String>,
        onFreshFeedParsed: (suspend (List<FeedArticle>) -> Unit)?,
    ): ServerFeed? {
        val fetched =
            try {
                withTimeoutOrNull(SERVER_FEED_TIMEOUT_MS) {
                    withContext(feedDispatcher) {
                        val response =
                            serverFeedBinConditionalFetch?.invoke(cachedMeta?.etag, cachedMeta?.lastModified)
                                ?: Networking.BinaryFeedFetch.Modified(serverFeedBinFetch())
                        when (response) {
                            is Networking.BinaryFeedFetch.NotModified -> {
                                val sentValidator =
                                    cachedMeta != null &&
                                        (!cachedMeta.etag.isNullOrBlank() || !cachedMeta.lastModified.isNullOrBlank())
                                if (!sentValidator) {
                                    null
                                } else {
                                    ServerFeed(
                                        articles = emptyList(),
                                        stamp = cachedMeta.stamp,
                                        unchanged = true,
                                        etag = response.etag ?: cachedMeta.etag,
                                        lastModified = response.lastModified ?: cachedMeta.lastModified,
                                    )
                                }
                            }
                            is Networking.BinaryFeedFetch.Modified -> {
                                // Stamp first: streams only the ~20-byte header so an unchanged
                                // feed costs <1 ms and never inflates the full payload.
                                val stamp = BinaryFeedParser.feedStamp(response.bytes)?.toString()
                                if (cachedMeta != null && stamp != null && stamp == cachedMeta.stamp) {
                                    ServerFeed(
                                        articles = emptyList(),
                                        stamp = stamp,
                                        unchanged = true,
                                        etag = response.etag ?: cachedMeta.etag,
                                        lastModified = response.lastModified ?: cachedMeta.lastModified,
                                    )
                                } else {
                                    streamPublishBinaryFeed(response, allowedLanguages, onFreshFeedParsed)
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.dev(TAG, "binary server feed failed ${e.javaClass.simpleName}", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.dev(TAG, "binary server feed invalid ${e.javaClass.simpleName}", e)
                null
            } catch (e: IllegalStateException) {
                Log.dev(TAG, "binary server feed state failure ${e.javaClass.simpleName}", e)
                null
            }
        return fetched?.takeIf { it.unchanged || it.publishedCount > 0 || it.articles.isNotEmpty() }
    }

    /**
     * Streams gzipped `news.bin` filtered to [allowedLanguages], delivers the
     * parsed articles to [onFreshFeedParsed] immediately before SQLCipher writes,
     * and persists them inside a single Room write transaction (skipping
     * `articlesByUrls` lookups altogether when the database starts empty).
     */
    private suspend fun streamPublishBinaryFeed(
        response: Networking.BinaryFeedFetch.Modified,
        allowedLanguages: Set<String>,
        onFreshFeedParsed: (suspend (List<FeedArticle>) -> Unit)?,
    ): ServerFeed? {
        val now = System.currentTimeMillis()
        val dbWasEmpty = !dao.hasAnyArticle()
        if (onFreshFeedParsed != null) {
            val collected = ArrayList<FeedArticle>()
            val generatedAt =
                try {
                    BinaryFeedParser.parseChunked(
                        bytes = response.bytes,
                        chunkSize = SQLITE_MAX_BIND_PARAMS,
                        allowedLanguages = allowedLanguages,
                    ) { chunk ->
                        collected.addAll(chunk)
                    }
                } catch (_: OutOfMemoryError) {
                    Log.dev(TAG, "streamPublishBinaryFeed OOM while parsing, keeping existing cache")
                    return null
                }
            if (generatedAt == null || collected.isEmpty()) return null
            // Render immediately from memory while Room persists in the background below.
            onFreshFeedParsed(collected)
            val wroteAny =
                try {
                    dao.runPublishTransaction {
                        var wrote = false
                        for (chunk in collected.chunked(SQLITE_MAX_BIND_PARAMS)) {
                            if (publishSingleChunk(chunk, now, skipExistingCheck = dbWasEmpty)) wrote = true
                        }
                        wrote
                    }
                } catch (_: OutOfMemoryError) {
                    Log.dev(TAG, "streamPublishBinaryFeed OOM while writing, keeping existing cache")
                    false
                }
            if (wroteAny) _feedRevision.value++
            return ServerFeed(
                articles = emptyList(),
                stamp = generatedAt.toString(),
                unchanged = false,
                etag = response.etag,
                lastModified = response.lastModified,
                alreadyPublished = true,
                publishedCount = collected.size,
            )
        }

        var totalArticles = 0
        var generatedAt: Long? = null
        val wroteAny =
            try {
                dao.runPublishTransaction {
                    var wrote = false
                    generatedAt =
                        BinaryFeedParser.parseChunked(
                            bytes = response.bytes,
                            chunkSize = SQLITE_MAX_BIND_PARAMS,
                            allowedLanguages = allowedLanguages,
                        ) { chunk ->
                            totalArticles += chunk.size
                            if (publishSingleChunk(chunk, now, skipExistingCheck = dbWasEmpty)) wrote = true
                        }
                    if (generatedAt == null || totalArticles == 0) {
                        throw MalformedBinaryFeedException()
                    }
                    wrote
                }
            } catch (_: MalformedBinaryFeedException) {
                return null
            } catch (_: OutOfMemoryError) {
                Log.dev(TAG, "streamPublishBinaryFeed OOM, keeping existing cache")
                return null
            }
        if (wroteAny) _feedRevision.value++
        val stamp = generatedAt?.toString() ?: return null
        return ServerFeed(
            articles = emptyList(),
            stamp = stamp,
            unchanged = false,
            etag = response.etag,
            lastModified = response.lastModified,
            alreadyPublished = true,
            publishedCount = totalArticles,
        )
    }

    private suspend fun fetchServerFeedJson(
        cachedMeta: ServerFeedCacheMeta?,
        allowedLanguages: Set<String>,
    ): ServerFeed? {
        val fetched =
            try {
                withTimeoutOrNull(SERVER_FEED_TIMEOUT_MS) {
                    withContext(feedDispatcher) {
                        val text = serverFeedFetch()
                        val stamp = ServerFeedParser.feedStamp(text)
                        if (cachedMeta != null && stamp != null && stamp == cachedMeta.stamp) {
                            ServerFeed(
                                articles = emptyList(),
                                stamp = stamp,
                                unchanged = true,
                                etag = cachedMeta.etag,
                                lastModified = cachedMeta.lastModified,
                            )
                        } else {
                            val parsed = ServerFeedParser.parse(text)
                            val filtered =
                                if (allowedLanguages.isEmpty()) {
                                    parsed
                                } else {
                                    parsed.filter { DeviceLanguages.allows(it.language, allowedLanguages) }
                                }
                            ServerFeed(filtered, stamp, unchanged = false)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.dev(TAG, "server feed failed ${e.javaClass.simpleName}", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.dev(TAG, "server feed invalid ${e.javaClass.simpleName}", e)
                null
            } catch (e: IllegalStateException) {
                Log.dev(TAG, "server feed state failure ${e.javaClass.simpleName}", e)
                null
            }
        return fetched?.takeIf { it.unchanged || it.articles.isNotEmpty() }
    }

    /**
     * Fallback crawl: fetches sources with bounded concurrency; each
     * source publishes to Room as soon as it lands. Returns the names
     * of sources that failed or timed out (a failing source never
     * fails the refresh).
     */
    suspend fun refreshFromSources(sources: List<NewsSource>): List<String> =
        coroutineScope {
            val permits = Semaphore(MAX_CONCURRENT_SOURCES)
            val failed =
                sources
                    .map { source ->
                        async { permits.withPermit { fetchAndPublish(source) } }
                    }.awaitAll()
                    .filterNotNull()
            failed
        }

    /**
     * On-device search over the local corpus only (no server search):
     * titles, source names, sitemap keywords, and the full text of
     * already-downloaded bodies. Ranked by [NewsSearch] (title hits
     * first, then source/keyword, then body-only); see its ceiling doc.
     */
    suspend fun search(
        query: String,
        inMemoryArticles: Collection<CachedArticle>? = null,
    ): List<CachedArticle> =
        withContext(feedDispatcher) {
            searchLocalCorpus(
                dao = dao,
                query = query,
                inMemoryArticles = inMemoryArticles,
                maxBindParams = SQLITE_MAX_BIND_PARAMS,
            )
        }

    /** Fetches + publishes one source; returns its name on failure/timeout, else null. */
    private suspend fun fetchAndPublish(source: NewsSource): String? {
        val startedNanos = System.nanoTime()
        Log.dev(TAG, "refresh source=${source.id} started")
        val articles =
            try {
                withTimeoutOrNull(sourceTimeoutMs) {
                    withContext(feedDispatcher) { fetchFeed(source.feedUrl, source.id, depth = 0) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                logSourceFailure(source.id, startedNanos, e)
                return source.name
            } catch (e: IllegalArgumentException) {
                logSourceFailure(source.id, startedNanos, e)
                return source.name
            } catch (e: IllegalStateException) {
                logSourceFailure(source.id, startedNanos, e)
                return source.name
            }
        val elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000
        if (articles == null) {
            Log.dev(TAG, "refresh source=${source.id} failed timeout after ${elapsedMs}ms")
            return source.name
        }
        val capped = FeedMerger.merge(listOf(articles), limit = Int.MAX_VALUE)
        if (capped.isNotEmpty()) publish(capped)
        val totalMs = (System.nanoTime() - startedNanos) / 1_000_000
        Log.dev(TAG, "refresh source=${source.id} landed articles=${capped.size} in ${totalMs}ms")
        return null
    }

    private fun logSourceFailure(
        sourceId: String,
        startedNanos: Long,
        error: Throwable,
    ) {
        val elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000
        Log.dev(TAG, "refresh source=$sourceId failed ${error.javaClass.simpleName} after ${elapsedMs}ms", error)
    }

    /**
     * Upserts one landed batch, preserving existing bookmark flags.
     * Returns false (and writes nothing) when the batch is already the
     * cached content: re-writing identical rows on every cold start
     * would re-emit the whole feed and re-run grouping for no change.
     * `fetchedAtMillis` is excluded from the comparison for that check.
     */
    private suspend fun publish(articles: List<FeedArticle>): Boolean {
        if (articles.isEmpty()) return false
        val now = System.currentTimeMillis()
        val dbWasEmpty = !dao.hasAnyArticle()
        var wroteAny = false
        try {
            wroteAny =
                dao.runPublishTransaction {
                    var wrote = false
                    for (chunk in articles.chunked(SQLITE_MAX_BIND_PARAMS)) {
                        if (publishSingleChunk(chunk, now, skipExistingCheck = dbWasEmpty)) wrote = true
                    }
                    wrote
                }
        } catch (e: OutOfMemoryError) {
            Log.dev(TAG, "publish OOM after partial write, keeping cache")
        }
        if (wroteAny) _feedRevision.value++
        return wroteAny
    }

    /**
     * Upserts only changed rows in [chunk], preserving `bookmarked` straight
     * from [NewsDao.articlesByUrls] (skipped altogether when [skipExistingCheck]
     * is true on an initially empty database).
     */
    private suspend fun publishSingleChunk(
        chunk: List<FeedArticle>,
        now: Long,
        skipExistingCheck: Boolean = false,
    ): Boolean {
        if (chunk.isEmpty()) return false
        if (skipExistingCheck) {
            val rows =
                chunk.map { article ->
                    article.toCachedArticle(fetchedAtMillis = now, bookmarked = false)
                }
            dao.upsertArticles(rows)
            return true
        }
        val existingByUrl = dao.articlesByUrls(chunk.map { it.url }).associateBy { it.url }
        val changed = ArrayList<CachedArticle>(chunk.size)
        for (article in chunk) {
            val existing = existingByUrl[article.url]
            val row =
                article.toCachedArticle(
                    fetchedAtMillis = now,
                    bookmarked = existing?.bookmarked == true,
                )
            if (existing == null || existing.copy(fetchedAtMillis = now) != row) {
                changed.add(row)
            }
        }
        if (changed.isEmpty()) return false
        dao.upsertArticles(changed)
        return true
    }

    /**
     * Fetches one feed document and, for a sitemap index, its newest
     * [MAX_INDEX_CHILDREN] children (in parallel, recursively, at most
     * [MAX_INDEX_DEPTH] levels deep). Runs in the caller's context —
     * [fetchAndPublish] confines it to [feedDispatcher].
     */
    private suspend fun fetchFeed(
        url: String,
        sourceId: String,
        depth: Int,
    ): List<FeedArticle> {
        val parsed = SitemapParser.parse(fetch(url), sourceId)
        if (parsed.childSitemaps.isEmpty() || depth >= MAX_INDEX_DEPTH) return parsed.articles
        // Indexes list newest child first; the first few carry today's news.
        return coroutineScope {
            parsed.childSitemaps
                .take(MAX_INDEX_CHILDREN)
                .map { child ->
                    async {
                        runCatching { fetchFeed(child, sourceId, depth + 1) }
                            .getOrElse {
                                if (it is CancellationException) throw it
                                Log.dev(TAG, "refresh source=$sourceId child fetch failed url=$child")
                                emptyList()
                            }
                    }
                }.awaitAll()
                .flatten()
        }
    }

    /**
     * Cached body if present and non-empty, otherwise fetch + extract
     * + cache. A page that extracts to nothing (JS shell, paywall wall
     * with no prose, homepage URL) is retried against its AMP /
     * `?output=1` variant before giving up, and an empty result is
     * never cached or returned as a blank reader: it throws
     * [IOException] so the reader shows its error + retry state.
     * Throws on fetch failure with no usable cache.
     */
    suspend fun articleBody(url: String): ExtractedArticle {
        dao.body(url)?.let { cached ->
            val extracted = cached.toExtracted(json)
            if (extracted.blocks.isNotEmpty()) return extracted
        }
        // Extraction is CPU-heavy HTML work: never on the caller's (Main) dispatcher.
        val html = fetch(url)
        var extracted = withContext(feedDispatcher) { ArticleExtractor.extract(html, url) }
        if (extracted.bodyChars < MIN_USABLE_BODY_CHARS) {
            val advertisedAmp = withContext(feedDispatcher) { ArticleExtractor.findAmpHtmlUrl(html, url) }
            val variants =
                buildList {
                    if (advertisedAmp != null) add(advertisedAmp)
                    for (variant in ampVariants(url)) {
                        if (variant != advertisedAmp) add(variant)
                    }
                }
            val candidates =
                coroutineScope {
                    variants
                        .map { variant ->
                            async {
                                try {
                                    withContext(feedDispatcher) { ArticleExtractor.extract(fetch(variant), url) }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: IOException) {
                                    Log.dev(TAG, "article variant failed url=$variant", e)
                                    null
                                }
                            }
                        }.awaitAll()
                        .filterNotNull()
                }
            for (candidate in candidates) {
                if (candidate.bodyChars > extracted.bodyChars) extracted = candidate
            }
        }
        if (extracted.blocks.isEmpty()) {
            throw IOException("No readable article content at $url")
        }
        dao.upsertBody(extracted.toCached(json))
        return extracted
    }

    /** AMP / print variants tried when the canonical page extracts poorly. */
    private fun ampVariants(url: String): List<String> {
        val trimmed = url.trim().trimEnd('/')
        val output = if (trimmed.contains('?')) "$trimmed&output=1" else "$trimmed?output=1"
        return listOf(output, "$trimmed/amp", "$trimmed?amp=1").filter { it != url }
    }

    /** Singleton accessor and crawl/cache sizing constants for [NewsRepository]. */
    companion object {
        private const val TAG = "NewsRepository"

        /** Overall per-source budget: fetch + follow index + parse + publish. */
        const val SOURCE_TIMEOUT_MS = 20_000L

        /**
         * Server-feed budget: one multi-MB object download + inflate
         * + parse. The per-source 20s budget misfired on the uncapped
         * feed and dropped the app into the on-device crawl.
         */
        private const val SERVER_FEED_TIMEOUT_MS = 180_000L
        private const val MAX_CONCURRENT_SOURCES = 16
        private const val MAX_INDEX_DEPTH = 2
        private const val MAX_INDEX_CHILDREN = 3

        /** Bodies shorter than this are retried against AMP variants. */
        private const val MIN_USABLE_BODY_CHARS = 240

        /** Keep SQLite IN (...) bind lists safely below SQLITE_MAX_VARIABLE_NUMBER (999). */
        private const val SQLITE_MAX_BIND_PARAMS = 500

        /** Canonical cache key for [allowedLanguages], or null when unfiltered. */
        internal fun canonicalLanguagesKey(allowedLanguages: Set<String>): String? =
            if (allowedLanguages.isEmpty()) null else allowedLanguages.sorted().joinToString(",")

        @Volatile
        private var instance: NewsRepository? = null

        fun get(context: Context): NewsRepository =
            instance ?: synchronized(this) {
                instance ?: NewsRepository(context.applicationContext).also { instance = it }
            }
    }
}
