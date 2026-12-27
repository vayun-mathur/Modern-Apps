package com.vayunmathur.podcasts.platform

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.vayunmathur.library.log.Log
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.domain.OfflineFeedEntry
import com.vayunmathur.podcasts.domain.PlaybackDomain
import java.io.File
import java.util.Locale

/**
 * Thread-safe, strictly read-only SQLite + FTS5 reader for the downloaded 853k-feed
 * offline podcast search index (`filesDir/search_index/podcasts_search.db`).
 *
 * Schema contract:
 * - `feeds(id, rank, title, author, description, url, image_url, language, categories,
 *   episode_count, newest_pub, popularity, itunes_id, explicit, guid)`
 * - `feeds_fts(title, author, description, categories, content='feeds', content_rowid='id',
 *   tokenize='porter unicode61')`
 */
class OfflineCatalogIndex(
    val dbFile: File,
) {
    private val lock = Any()
    private var db: SQLiteDatabase? = null

    /** True when the offline search database exists on disk and opens read-only. */
    fun isAvailable(): Boolean = synchronized(lock) { openIfNeeded() != null }

    /** Closes any cached read-only handle (call before swapping or deleting the DB file). */
    fun close() =
        synchronized(lock) {
            runCatching { db?.close() }
            db = null
        }

    /** Returns total feed row count in `feeds`, or `0` if unavailable. */
    fun countFeeds(): Long =
        synchronized(lock) {
            val database = openIfNeeded() ?: return 0L
            runCatching {
                database.rawQuery("SELECT COUNT(*) FROM feeds", null).use { c ->
                    if (c.moveToFirst()) c.getLong(0) else 0L
                }
            }.getOrDefault(0L)
        }

    /** Fetches one feed by its integer primary key [id], or `null` if absent. */
    fun getById(id: Long): OfflineFeedEntry? =
        synchronized(lock) {
            val database = openIfNeeded() ?: return null
            runCatching {
                database
                    .rawQuery(
                        "SELECT $SELECT_COLUMNS FROM feeds WHERE id = ? LIMIT 1",
                        arrayOf(id.toString()),
                    ).use { cursor ->
                        if (cursor.moveToFirst()) readRow(cursor) else null
                    }
            }.getOrNull()
        }

    /**
     * Queries all indexed feeds by title, author, description, and category using FTS5
     * (`feeds_fts`) with weighted BM25 + popularity ranking, falling back to case-insensitive
     * `LIKE` matching if FTS5 is unavailable.
     */
    fun search(
        query: String,
        category: String? = null,
        limit: Int = DEFAULT_LIMIT,
    ): List<OfflineFeedEntry> =
        synchronized(lock) {
            val database = openIfNeeded() ?: return emptyList()
            val boundedLimit = limit.coerceIn(1, MAX_LIMIT)
            val catTokens = extractQueryTokens(category.orEmpty())
            val ftsQuery = buildFtsQuery(query, prefixAll = false)
            if (ftsQuery == null) {
                return queryBrowse(database, catTokens, boundedLimit)
            }
            return try {
                val primary = queryFts5(database, ftsQuery, catTokens, boundedLimit)
                if (primary.isNotEmpty()) {
                    primary
                } else {
                    val broad = buildFtsQuery(query, prefixAll = true)
                    if (broad != null && broad != ftsQuery) {
                        queryFts5(database, broad, catTokens, boundedLimit)
                    } else {
                        emptyList()
                    }
                }
            } catch (err: SQLiteException) {
                Log.debug(TAG, "FTS5 unavailable, falling back to LIKE search", err)
                queryLikeFallback(database, query, catTokens, boundedLimit)
            }
        }

    private fun queryFts5(
        database: SQLiteDatabase,
        ftsQuery: String,
        categoryTokens: List<String>,
        limit: Int,
    ): List<OfflineFeedEntry> {
        val sql =
            buildString {
                append("SELECT $SELECT_PREFIXED_COLUMNS FROM feeds_fts ")
                append("INNER JOIN feeds f ON f.id = feeds_fts.rowid ")
                append("WHERE feeds_fts MATCH ?")
                appendCategoryClause(this, categoryTokens)
                append(" ORDER BY bm25(feeds_fts, 10.0, 5.0, 1.0, 2.0) - (f.popularity * 1.5), f.rank ASC")
                append(" LIMIT ?")
            }
        val args =
            buildList {
                add(ftsQuery)
                categoryTokens.forEach { add("%$it%") }
                add(limit.toString())
            }.toTypedArray()
        return queryRows(database, sql, args)
    }

    private fun queryLikeFallback(
        database: SQLiteDatabase,
        rawQuery: String,
        categoryTokens: List<String>,
        limit: Int,
    ): List<OfflineFeedEntry> {
        val tokens = extractQueryTokens(rawQuery)
        if (tokens.isEmpty()) return queryBrowse(database, categoryTokens, limit)
        val tokenClauses =
            tokens.joinToString(" AND ") {
                "(LOWER(f.title) LIKE ? OR LOWER(f.author) LIKE ? " +
                    "OR LOWER(f.description) LIKE ? OR LOWER(f.categories) LIKE ?)"
            }
        val sql =
            buildString {
                append("SELECT $SELECT_PREFIXED_COLUMNS FROM feeds f WHERE ")
                append(tokenClauses)
                appendCategoryClause(this, categoryTokens)
                append(" ORDER BY f.popularity DESC, f.rank ASC LIMIT ?")
            }
        val args =
            buildList {
                for (token in tokens) {
                    val pattern = "%$token%"
                    repeat(LIKE_COLUMNS_PER_TOKEN) { add(pattern) }
                }
                categoryTokens.forEach { add("%$it%") }
                add(limit.toString())
            }.toTypedArray()
        return runCatching { queryRows(database, sql, args) }.getOrDefault(emptyList())
    }

    private fun queryBrowse(
        database: SQLiteDatabase,
        categoryTokens: List<String>,
        limit: Int,
    ): List<OfflineFeedEntry> {
        val sql =
            buildString {
                append("SELECT $SELECT_PREFIXED_COLUMNS FROM feeds f")
                if (categoryTokens.isNotEmpty()) {
                    append(" WHERE ")
                    append(categoryTokens.joinToString(" AND ") { "LOWER(f.categories) LIKE ?" })
                }
                append(" ORDER BY f.rank ASC LIMIT ?")
            }
        val args =
            buildList {
                categoryTokens.forEach { add("%$it%") }
                add(limit.toString())
            }.toTypedArray()
        return runCatching { queryRows(database, sql, args) }.getOrDefault(emptyList())
    }

    private fun appendCategoryClause(
        builder: StringBuilder,
        categoryTokens: List<String>,
    ) {
        for (idx in categoryTokens.indices) {
            builder.append(" AND LOWER(f.categories) LIKE ?")
        }
    }

    private fun queryRows(
        database: SQLiteDatabase,
        sql: String,
        args: Array<String>,
    ): List<OfflineFeedEntry> {
        val results = mutableListOf<OfflineFeedEntry>()
        database.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                results += readRow(cursor)
            }
        }
        return results
    }

    private fun openIfNeeded(): SQLiteDatabase? {
        val current = db
        if (current != null && current.isOpen) return current
        if (!dbFile.isFile || dbFile.length() < MIN_SQLITE_BYTES) return null
        return runCatching {
            SQLiteDatabase
                .openDatabase(
                    dbFile.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY,
                ).also { opened ->
                    db = opened
                }
        }.onFailure { err ->
            Log.error(TAG, "Failed to open offline search index read-only", err)
        }.getOrNull()
    }

    private fun readRow(c: Cursor): OfflineFeedEntry {
        val newestRaw = c.getLong(COL_NEWEST_PUB)
        val newestMs = if (newestRaw in 1L until EPOCH_SECONDS_THRESHOLD) newestRaw * 1_000L else newestRaw
        val artwork = c.getString(COL_IMAGE_URL)?.trim()?.takeIf(PlaybackDomain::isHttpUrl)
        val lang = c.getString(COL_LANGUAGE)?.trim()?.takeIf { it.isNotEmpty() }
        return OfflineFeedEntry(
            id = c.getLong(COL_ID),
            rank = c.getInt(COL_RANK),
            title = c.getString(COL_TITLE).orEmpty().trim(),
            author = c.getString(COL_AUTHOR).orEmpty().trim(),
            description = PlaybackDomain.stripShowNotesHtml(c.getString(COL_DESCRIPTION).orEmpty()),
            rssUrl = c.getString(COL_URL).orEmpty().trim(),
            artworkUrl = artwork,
            language = lang,
            categories = formatCategories(c.getString(COL_CATEGORIES).orEmpty()),
            episodeCount = c.getInt(COL_EPISODE_COUNT).coerceAtLeast(0),
            newestPubMillis = newestMs.coerceAtLeast(0L),
            popularity = c.getInt(COL_POPULARITY),
        )
    }

    /** Path, verification, FTS5 query sanitisation, and model-mapping helpers for [OfflineCatalogIndex]. */
    companion object {
        private const val TAG = "OfflineCatalogIndex"
        private const val DIR_NAME = "search_index"
        private const val FILE_NAME = "podcasts_search.db"
        private const val DEFAULT_LIMIT = 50
        private const val MAX_LIMIT = 150
        private const val MAX_QUERY_TOKENS = 8
        private const val MIN_SQLITE_BYTES = 100L
        private const val EPOCH_SECONDS_THRESHOLD = 10_000_000_000L
        private const val LIKE_COLUMNS_PER_TOKEN = 4
        private val TOKEN_REGEX = Regex("""[\p{L}\p{N}]+""")

        private const val COL_ID = 0
        private const val COL_RANK = 1
        private const val COL_TITLE = 2
        private const val COL_AUTHOR = 3
        private const val COL_DESCRIPTION = 4
        private const val COL_URL = 5
        private const val COL_IMAGE_URL = 6
        private const val COL_LANGUAGE = 7
        private const val COL_CATEGORIES = 8
        private const val COL_EPISODE_COUNT = 9
        private const val COL_NEWEST_PUB = 10
        private const val COL_POPULARITY = 11

        private const val SELECT_COLUMNS =
            "id, rank, title, author, description, url, image_url, language, " +
                "categories, episode_count, newest_pub, popularity"

        private const val SELECT_PREFIXED_COLUMNS =
            "f.id, f.rank, f.title, f.author, f.description, f.url, f.image_url, f.language, " +
                "f.categories, f.episode_count, f.newest_pub, f.popularity"

        /** Default on-device path for the downloaded offline SQLite + FTS5 search index. */
        fun defaultFile(context: Context): File = File(File(context.applicationContext.filesDir, DIR_NAME), FILE_NAME)

        /** Extracts lowercase alphanumeric tokens from arbitrary user text. */
        internal fun extractQueryTokens(rawQuery: String): List<String> =
            TOKEN_REGEX
                .findAll(rawQuery.trim())
                .map { it.value.lowercase(Locale.US) }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_QUERY_TOKENS)
                .toList()

        /**
         * Converts arbitrary user text into a safe FTS5 MATCH expression.
         * Quotes each token and attaches `*` prefix wildcard to the trailing token (or every token
         * when [prefixAll] is true) so typeahead remains fast and exact words stay precise.
         */
        fun buildFtsQuery(
            rawQuery: String,
            prefixAll: Boolean = false,
        ): String? {
            val tokens = extractQueryTokens(rawQuery)
            if (tokens.isEmpty()) return null
            val lastIdx = tokens.lastIndex
            return tokens
                .mapIndexed { idx, token ->
                    if (prefixAll || idx == lastIdx) "\"$token\"*" else "\"$token\""
                }.joinToString(" ")
        }

        /** Formats comma-separated lowercase DB categories into readable title-cased labels. */
        internal fun formatCategories(raw: String): String =
            raw
                .split(',')
                .map { part ->
                    part
                        .trim()
                        .split(' ')
                        .filter { it.isNotEmpty() }
                        .joinToString(" ") { word ->
                            word.replaceFirstChar { ch ->
                                if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
                            }
                        }
                }.filter { it.isNotEmpty() }
                .distinct()
                .joinToString(", ")

        /** Maps an [OfflineFeedEntry] to a [PodcastShow] linked to `static.maproj.org/podcasts/v1/feeds/{id}.json`. */
        fun toPodcastShow(
            entry: OfflineFeedEntry,
            feedUrlForId: (String) -> String,
            existing: PodcastShow? = null,
        ): PodcastShow {
            val catalogId = entry.id.toString()
            return PodcastShow(
                id = catalogId,
                title = entry.title,
                author = entry.author,
                description = entry.description,
                feedUrl = feedUrlForId(catalogId),
                catalogId = catalogId,
                artworkUrl = entry.artworkUrl ?: existing?.artworkUrl,
                categories = entry.categories,
                language = entry.language,
                subscribed = existing?.subscribed ?: false,
                subscribedAtMillis = existing?.subscribedAtMillis ?: 0L,
                lastRefreshedMillis = existing?.lastRefreshedMillis ?: 0L,
                playbackSpeed = existing?.playbackSpeed ?: PlaybackDomain.DEFAULT_SPEED,
            )
        }

        /** Verifies that [candidate] is a readable SQLite DB with the expected `feeds` table. */
        fun verifyIndexFile(candidate: File): Long? {
            if (!candidate.isFile || candidate.length() < MIN_SQLITE_BYTES) return null
            return runCatching {
                SQLiteDatabase
                    .openDatabase(
                        candidate.absolutePath,
                        null,
                        SQLiteDatabase.OPEN_READONLY,
                    ).use { database ->
                        database.rawQuery("SELECT COUNT(*) FROM feeds", null).use { c ->
                            if (c.moveToFirst()) c.getLong(0) else null
                        }
                    }
            }.getOrNull()
        }
    }
}
