package com.vayunmathur.news.data

import android.content.Context
import androidx.sqlite.SQLiteException
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.news.domain.ArticleExtra
import com.vayunmathur.news.domain.ArticleExtractor
import com.vayunmathur.news.domain.BinaryFeedParser
import com.vayunmathur.news.domain.DeviceLanguages
import com.vayunmathur.news.domain.ExtractedArticle
import com.vayunmathur.news.domain.FeedArticle
import com.vayunmathur.news.domain.ServerFeedParser
import com.vayunmathur.news.domain.isHttpUrl
import com.vayunmathur.news.network.Networking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the Room cache and all feed/article fetching. The [fetch] seam
 * defaults to [Networking.fetchText] and fetches publisher article HTML
 * directly on-device (replaced by a fake in unit tests so no test touches
 * the network). The feed goes exclusively through the R2 static snapshots
 * ([serverFeedBinConditionalFetch] / [serverFeedBinFetch] for `news.bin`,
 * falling back to [serverFeedFetch] for `news.json`; there is no origin
 * news endpoint and no on-device source crawl). Bodies are extracted on
 * device only.
 */
class NewsRepository internal constructor(
    context: Context,
    private val fetch: suspend (String) -> String,
    private val feedDispatcher: CoroutineDispatcher = Dispatchers.Default,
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

    private val _bodyRevision = MutableStateFlow(0L)

    /** Monotonic counter incremented when a cached extracted body is written or cleared. */
    val bodyRevision: StateFlow<Long> = _bodyRevision.asStateFlow()

    private val dao get() = db.newsDao()
    private val json = Json { ignoreUnknownKeys = true }

    /** Single-flight registry deduplicating concurrent body fetches per article URL. */
    private val inFlightBodies = ConcurrentHashMap<String, CompletableDeferred<ExtractedArticle>>()

    val articles: Flow<List<CachedArticle>> get() = dao.observeArticles()
    val bookmarked: Flow<List<CachedArticle>> get() = dao.observeBookmarked()
    val bookmarkedUrls: Flow<Set<String>> get() = dao.observeBookmarkedUrls().map { it.toHashSet() }

    /** One-shot snapshot of cached extracted article bylines for `author=` curated queries. */
    suspend fun articleExtrasSnapshot(): Map<String, ArticleExtra> {
        val rows = dao.allBylines()
        if (rows.isEmpty()) return emptyMap()
        return rows.associate { it.url to ArticleExtra(byline = it.byline) }
    }

    /** Fast bounded newest-first snapshot for Phase-1 cold-start rendering. */
    suspend fun recentArticlesSnapshot(limit: Int): List<CachedArticle> = dao.recentArticles(limit)

    /** One-shot newest-first snapshot of the full article corpus. */
    suspend fun allArticlesSnapshot(): List<CachedArticle> = dao.allArticlesOrdered()

    suspend fun isBookmarked(url: String): Boolean = dao.article(url)?.bookmarked == true

    suspend fun setBookmarked(
        url: String,
        bookmarked: Boolean,
    ) = dao.setBookmarked(url, bookmarked)

    /** Clears all cached articles, bodies, and server-feed validators (used by tests for clean isolation). */
    internal suspend fun clearCache() {
        dao.deleteAllArticles()
        dao.deleteAllBodies()
        mergedFeedMeta = null
        writePersistedFeedCacheMeta(ServerFeedCacheMeta())
        _feedRevision.value++
        _bodyRevision.value++
    }

    /**
     * Fetches the static server feed (`news.bin` conditional GET, falling back
     * to the static `news.json` snapshot) and merges it into Room. Every source
     * the server carries is always included — there is no client-side
     * enabled-source filter; categories and search are the filters.
     *
     * - When [allowedLanguages] is non-empty, articles in non-device languages
     *   are filtered out during streaming ingest so Room/SQLCipher only writes
     *   articles the device can actually show. The ingested language set is
     *   persisted in [ServerFeedCacheMeta.languages] so adding a device
     *   language automatically re-ingests on the next open.
     * - When [onFreshFeedParsed] is supplied, freshly parsed server articles
     *   are delivered to the caller immediately after parsing — before Room
     *   finishes writing — so a cold/empty launch renders quickly instead of
     *   waiting for SQLCipher persistence.
     *
     * Returns `true` when the static feed succeeded (including `304 Not
     * Modified` or a matching `generated_at` stamp). Returns `false` when the
     * static feed fails, times out, or parses empty — the cached Room feed
     * stays untouched and visible.
     */
    suspend fun refresh(
        allowedLanguages: Set<String> = emptySet(),
        onFreshFeedParsed: (suspend (List<FeedArticle>) -> Unit)? = null,
    ): Boolean {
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
                return true
            }
            if (serverFeed.alreadyPublished) {
                if (serverFeed.publishedCount > 0) rememberFeedCacheMeta(meta)
                Log.dev(TAG, "refresh server feed streamed articles=${serverFeed.publishedCount}")
                return true
            }
            // No article-count cap anywhere: the whole published
            // feed enters Room and nothing is pruned by count.
            val published =
                withContext(feedDispatcher) {
                    if (serverFeed.articles.isNotEmpty()) {
                        onFreshFeedParsed?.invoke(serverFeed.articles)
                        publish(serverFeed.articles)
                    }
                    serverFeed.articles
                }
            if (published.isNotEmpty()) rememberFeedCacheMeta(meta)
            Log.dev(TAG, "refresh server feed landed articles=${published.size}")
            return true
        }
        Log.dev(TAG, "refresh static server feed unavailable; keeping cached feed")
        return false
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
     * On-device search over the local corpus only (no server search):
     * titles, source names, feed keywords, and the full text of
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
     * Cached body if present and non-empty, otherwise fetch + extract
     * + cache. Concurrent callers for the same [url] (for example, a
     * background bookmark prefetch and an immediate reader open) share
     * one in-flight network fetch. A page that extracts to nothing (JS
     * shell, paywall wall with no prose, homepage URL) is retried
     * against its AMP / `?output=1` variant before giving up, and an
     * empty result is never cached or returned as a blank reader: it
     * throws [IOException] so the reader shows its error + retry state.
     * Throws on fetch failure with no usable cache.
     */
    suspend fun articleBody(url: String): ExtractedArticle {
        dao.body(url)?.let { cached ->
            val extracted = cached.toExtracted(json)
            if (extracted.blocks.isNotEmpty()) return extracted
        }
        val mine = CompletableDeferred<ExtractedArticle>()
        val existing = inFlightBodies.putIfAbsent(url, mine)
        if (existing != null) {
            return awaitInFlightOrRetry(url, existing)
        }
        return runInFlightBody(url, mine)
    }

    private suspend fun runInFlightBody(
        url: String,
        mine: CompletableDeferred<ExtractedArticle>,
    ): ExtractedArticle {
        var failure: Exception? = null
        try {
            val extracted = fetchAndCacheArticleBody(url)
            mine.complete(extracted)
            return extracted
        } catch (e: CancellationException) {
            mine.completeExceptionally(e)
            throw e
        } catch (e: IOException) {
            failure = e
        } catch (e: SQLiteException) {
            failure = e
        } catch (e: IllegalArgumentException) {
            failure = e
        } catch (e: IllegalStateException) {
            failure = e
        } finally {
            failure?.let { mine.completeExceptionally(it) }
            if (!mine.isCompleted) mine.cancel()
            inFlightBodies.remove(url, mine)
        }
        throw failure
    }

    /**
     * Best-effort off-main prefetch for a bookmarked/saved article:
     * downloads, extracts, and caches [url] in Room if not already cached
     * so saved articles open cleanly offline even if never opened while
     * online. Deduplicates in-flight fetches with [articleBody] and fails
     * silently (returning `false`) when offline or unextractable.
     */
    suspend fun prefetchArticleBody(url: String): Boolean {
        if (!isHttpUrl(url)) return false
        return try {
            withContext(feedDispatcher) {
                articleBody(url)
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.dev(TAG, "offline save prefetch failed url=$url", e)
            false
        } catch (e: SQLiteException) {
            Log.dev(TAG, "offline save prefetch db failed url=$url", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.dev(TAG, "offline save prefetch invalid url=$url", e)
            false
        } catch (e: IllegalStateException) {
            Log.dev(TAG, "offline save prefetch state failed url=$url", e)
            false
        }
    }

    private suspend fun awaitInFlightOrRetry(
        url: String,
        existing: CompletableDeferred<ExtractedArticle>,
    ): ExtractedArticle =
        try {
            existing.await()
        } catch (e: CancellationException) {
            // Re-throw if THIS caller was cancelled; if only the owner of
            // `existing` was cancelled, run our own fetch cleanly.
            currentCoroutineContext().ensureActive()
            Log.dev(TAG, "in-flight owner cancelled, retrying url=$url", e)
            articleBody(url)
        }

    private suspend fun fetchAndCacheArticleBody(url: String): ExtractedArticle {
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
        _bodyRevision.value++
        return extracted
    }

    /** AMP / print variants tried when the canonical page extracts poorly. */
    private fun ampVariants(url: String): List<String> {
        val trimmed = url.trim().trimEnd('/')
        val output = if (trimmed.contains('?')) "$trimmed&output=1" else "$trimmed?output=1"
        return listOf(output, "$trimmed/amp", "$trimmed?amp=1").filter { it != url }
    }

    /** Singleton accessor and feed/cache sizing constants for [NewsRepository]. */
    companion object {
        private const val TAG = "NewsRepository"

        /** Static server-feed budget: one multi-MB object download + inflate + parse. */
        private const val SERVER_FEED_TIMEOUT_MS = 180_000L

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
