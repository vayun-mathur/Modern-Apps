package com.vayunmathur.news.data

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.execSQL
import com.vayunmathur.library.util.DatabaseMigrations
import kotlinx.coroutines.flow.Flow

const val DB_NAME = "news-db"

/** Cached feed stub. [bookmarked] rows survive feed pruning. */
@Entity(
    indices = [
        Index(value = ["publishedAtMillis"]),
        Index(value = ["bookmarked", "publishedAtMillis"]),
        Index(value = ["sourceId", "publishedAtMillis"]),
    ],
)
data class CachedArticle(
    @PrimaryKey val url: String,
    val sourceId: String,
    val title: String,
    val publishedAtMillis: Long,
    val imageUrl: String? = null,
    val keywords: String = "",
    val fetchedAtMillis: Long = 0L,
    val bookmarked: Boolean = false,
    /** Server story assignment (`story_id`); null when the server left the article ungrouped. */
    val storyId: String? = null,
    /** Server-generated one-line story summary; never extracted text. */
    val storyOneLiner: String? = null,
    /** Server canonical story headline, if any. */
    val storyTitle: String? = null,
    /** Server headline topics, comma-joined (`science,technology`); empty when none. */
    val topics: String = "",
    /** Independent tellings in the story (verbatim copies count once); null when unsupplied. */
    val storyIndependent: Int? = null,
    /**
     * Per-article language as stated by the feed (server `language`),
     * NOT the source catalog default: generated catalog rows default
     * thousands of non-English sources to "en", which silently
     * defeated the device-language filter.
     */
    val language: String? = null,
)

/** Cached extracted body (blocks as JSON), so read articles open offline. */
@Entity
data class CachedBody(
    @PrimaryKey val url: String,
    val title: String,
    val byline: String? = null,
    val publishedAtMillis: Long? = null,
    val heroImageUrl: String? = null,
    val blocksJson: String = "[]",
    val fetchedAtMillis: Long = 0L,
)

/** Lightweight projection of cached extracted article bylines for `author=` queries. */
data class CachedBylineRow(
    val url: String,
    val byline: String,
)

/** Room DAO for cached article stubs, downloaded bodies, bookmarks, and local search. */
@Dao
interface NewsDao {
    @Query("SELECT * FROM CachedArticle ORDER BY publishedAtMillis DESC")
    fun observeArticles(): Flow<List<CachedArticle>>

    /** Bounded newest-first window for fast Phase-1 cold-start rendering via the publishedAtMillis index. */
    @Query("SELECT * FROM CachedArticle ORDER BY publishedAtMillis DESC LIMIT :limit")
    suspend fun recentArticles(limit: Int): List<CachedArticle>

    /** One-shot newest-first snapshot of the full corpus (avoids bookmark-triggered re-emissions). */
    @Query("SELECT * FROM CachedArticle ORDER BY publishedAtMillis DESC")
    suspend fun allArticlesOrdered(): List<CachedArticle>

    @Query("SELECT * FROM CachedArticle WHERE bookmarked = 1 ORDER BY publishedAtMillis DESC")
    fun observeBookmarked(): Flow<List<CachedArticle>>

    /** Lightweight live set of bookmarked URLs (uses the bookmarked index without scanning the corpus). */
    @Query("SELECT url FROM CachedArticle WHERE bookmarked = 1")
    fun observeBookmarkedUrls(): Flow<List<String>>

    @Query("SELECT * FROM CachedArticle WHERE url = :url")
    suspend fun article(url: String): CachedArticle?

    /** O(1) check for whether any cached article exists (avoids skipping fetch on an empty DB). */
    @Query("SELECT EXISTS(SELECT 1 FROM CachedArticle LIMIT 1)")
    suspend fun hasAnyArticle(): Boolean

    /** One-shot snapshot of the whole cache (publish compares against it to skip no-op writes). */
    @Query("SELECT * FROM CachedArticle")
    suspend fun allArticles(): List<CachedArticle>

    /** Bookmarked subset of [urls], in one query (publish must not query per article). */
    @Query("SELECT url FROM CachedArticle WHERE bookmarked = 1 AND url IN (:urls)")
    suspend fun bookmarkedUrls(urls: List<String>): List<String>

    @Query("SELECT * FROM CachedBody WHERE url = :url")
    suspend fun body(url: String): CachedBody?

    /** One-shot url->byline rows from cached extracted bodies for `author=` curated queries. */
    @Query("SELECT url, byline FROM CachedBody WHERE byline IS NOT NULL AND byline != ''")
    suspend fun allBylines(): List<CachedBylineRow>

    // --- On-device search candidates (fallback when no in-memory corpus is supplied) ---

    /** Substring query on title and keywords. */
    @Query(
        "SELECT * FROM CachedArticle WHERE title LIKE '%' || :term || '%' " +
            "OR keywords LIKE '%' || :term || '%' ORDER BY publishedAtMillis DESC LIMIT 200",
    )
    suspend fun searchStubHits(term: String): List<CachedArticle>

    /** All stubs from [sourceIds] (source-name search resolves names to ids in the repository). */
    @Query("SELECT * FROM CachedArticle WHERE sourceId IN (:sourceIds) ORDER BY publishedAtMillis DESC LIMIT 200")
    suspend fun articlesForSources(sourceIds: List<String>): List<CachedArticle>

    /** URLs whose downloaded body text contains [term] (blocksJson holds the paragraph text). */
    @Query("SELECT url FROM CachedBody WHERE blocksJson LIKE '%' || :term || '%' LIMIT 200")
    suspend fun bodyHitUrls(term: String): List<String>

    @Query("SELECT * FROM CachedArticle WHERE url IN (:urls)")
    suspend fun articlesByUrls(urls: List<String>): List<CachedArticle>

    @Upsert
    suspend fun upsertArticles(articles: List<CachedArticle>)

    /** Runs a multi-chunk publish inside one SQLite write transaction (1 fsync, 1 invalidation). */
    @Transaction
    suspend fun runPublishTransaction(block: suspend () -> Boolean): Boolean = block()

    @Upsert
    suspend fun upsertBody(body: CachedBody)

    @Query("UPDATE CachedArticle SET bookmarked = :bookmarked WHERE url = :url")
    suspend fun setBookmarked(
        url: String,
        bookmarked: Boolean,
    )

    /** Prunes unbookmarked stubs older than the newest [keep] rows. */
    @Query(
        "DELETE FROM CachedArticle WHERE bookmarked = 0 AND url NOT IN " +
            "(SELECT url FROM CachedArticle ORDER BY publishedAtMillis DESC LIMIT :keep)",
    )
    suspend fun pruneArticles(keep: Int)

    @Query("DELETE FROM CachedArticle")
    suspend fun deleteAllArticles()

    @Query("DELETE FROM CachedBody")
    suspend fun deleteAllBodies()
}

/** Encrypted Room database holding the news feed stub and extracted body cache. */
@Database(
    entities = [CachedArticle::class, CachedBody::class],
    version = 8,
    exportSchema = true,
)
abstract class NewsDatabase : RoomDatabase() {
    abstract fun newsDao(): NewsDao

    /** Schema migrations for [NewsDatabase]. */
    companion object : DatabaseMigrations {
        override val migrations =
            listOf(
                // v2: server story grouping fields (nullable for ungrouped articles).
                Migration(1, 2) {
                    it.execSQL("ALTER TABLE `CachedArticle` ADD COLUMN `storyId` TEXT")
                    it.execSQL("ALTER TABLE `CachedArticle` ADD COLUMN `storyOneLiner` TEXT")
                    it.execSQL("ALTER TABLE `CachedArticle` ADD COLUMN `storyTitle` TEXT")
                },
                // v3: server headline topics for Science/Technology filing.
                Migration(2, 3) {
                    it.execSQL("ALTER TABLE `CachedArticle` ADD COLUMN `topics` TEXT NOT NULL DEFAULT ''")
                },
                // v4: independent-tellings count for story ranking.
                Migration(3, 4) {
                    it.execSQL("ALTER TABLE `CachedArticle` ADD COLUMN `storyIndependent` INTEGER")
                },
                // v5: per-article feed language (catalog defaults lie).
                Migration(4, 5) {
                    it.execSQL("ALTER TABLE `CachedArticle` ADD COLUMN `language` TEXT")
                },
                // v6: secondary indices for feed and bookmark ordering by publishedAtMillis.
                Migration(5, 6) {
                    it.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_CachedArticle_publishedAtMillis` " +
                            "ON `CachedArticle` (`publishedAtMillis`)",
                    )
                    it.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_CachedArticle_bookmarked_publishedAtMillis` " +
                            "ON `CachedArticle` (`bookmarked`, `publishedAtMillis`)",
                    )
                },
                // v7: sourceId index + FTS4 virtual table (superseded in v8 by in-memory search).
                Migration(6, 7) {
                    it.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_CachedArticle_sourceId_publishedAtMillis` " +
                            "ON `CachedArticle` (`sourceId`, `publishedAtMillis`)",
                    )
                    it.execSQL(
                        "CREATE VIRTUAL TABLE IF NOT EXISTS `CachedArticleFts` USING FTS4(" +
                            "`title` TEXT NOT NULL, `keywords` TEXT NOT NULL, " +
                            "tokenize=unicode61 `remove_diacritics=1`, content=`CachedArticle`)",
                    )
                    it.execSQL("INSERT INTO `CachedArticleFts`(`CachedArticleFts`) VALUES('rebuild')")
                },
                // v8: drop CachedArticleFts + triggers so bulk SQLCipher ingests avoid per-row FTS writes.
                Migration(7, 8) {
                    it.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_CachedArticleFts_BEFORE_UPDATE")
                    it.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_CachedArticleFts_BEFORE_DELETE")
                    it.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_CachedArticleFts_AFTER_UPDATE")
                    it.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_CachedArticleFts_AFTER_INSERT")
                    it.execSQL("DROP TABLE IF EXISTS `CachedArticleFts`")
                },
            )
    }
}
