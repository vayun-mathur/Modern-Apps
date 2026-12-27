package com.vayunmathur.podcasts.platform

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.network.Networking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class OfflineCatalogIndexTest {
    private lateinit var tempDir: File
    private lateinit var dbFile: File
    private lateinit var index: OfflineCatalogIndex

    @Before
    fun setUp() {
        tempDir =
            File(System.getProperty("java.io.tmpdir"), "podcasts-fts-unit-test").apply {
                deleteRecursively()
                mkdirs()
            }
        dbFile = File(tempDir, "podcasts_search.db")
        createBaseSearchDb(dbFile)
        index = OfflineCatalogIndex(dbFile)
    }

    @After
    fun tearDown() {
        if (::index.isInitialized) index.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun buildsSafeFts5QueriesFromArbitraryInput() {
        assertNull(OfflineCatalogIndex.buildFtsQuery("   "))
        assertNull(OfflineCatalogIndex.buildFtsQuery("---***()"))
        assertEquals("\"invisible\"*", OfflineCatalogIndex.buildFtsQuery("Invisible"))
        assertEquals("\"roman\" \"mars\"*", OfflineCatalogIndex.buildFtsQuery("Roman Mars"))
        assertEquals("\"roman\"* \"mars\"*", OfflineCatalogIndex.buildFtsQuery("Roman Mars", prefixAll = true))
        assertEquals("\"99\" \"invisible\"*", OfflineCatalogIndex.buildFtsQuery("99% Invisible!"))
    }

    @Test
    fun verifiesExactFts5SchemaAndBm25RankingWithBundledSqlite() {
        val ftsFile = File(tempDir, "fts5_podcasts.db")
        val conn = BundledSQLiteDriver().open(ftsFile.absolutePath)
        try {
            conn.execSQL(CREATE_FEEDS_SQL)
            conn.execSQL(CREATE_FTS5_SQL)
            conn.execSQL(INSERT_FEEDS_SQL)
            conn.execSQL("INSERT INTO feeds_fts(feeds_fts) VALUES('rebuild');")

            val ftsQuery = requireNotNull(OfflineCatalogIndex.buildFtsQuery("Roman Mars"))
            val stmt =
                conn.prepare(
                    "SELECT f.id, f.title FROM feeds_fts " +
                        "INNER JOIN feeds f ON f.id = feeds_fts.rowid " +
                        "WHERE feeds_fts MATCH ? " +
                        "ORDER BY bm25(feeds_fts, 10.0, 5.0, 1.0, 2.0) - (f.popularity * 1.5), f.rank ASC " +
                        "LIMIT 10",
                )
            try {
                stmt.bindText(1, ftsQuery)
                assertTrue(stmt.step())
                assertEquals(387129L, stmt.getLong(0))
                assertEquals("99% Invisible", stmt.getText(1))
                assertFalse(stmt.step())
            } finally {
                stmt.close()
            }
        } finally {
            conn.close()
        }
    }

    @Test
    fun opensVerifiesCountsAndQueriesFeedsByTitleAuthorDescriptionAndCategory() {
        assertTrue(index.isAvailable())
        assertEquals(3L, index.countFeeds())
        assertEquals(3L, OfflineCatalogIndex.verifyIndexFile(dbFile))

        val byTitle = index.search("99% Invisible")
        assertEquals(1, byTitle.size)
        assertEquals(387129L, byTitle.first().id)
        assertEquals("99% Invisible", byTitle.first().title)
        assertEquals("Roman Mars", byTitle.first().author)
        assertEquals("Arts, Design", byTitle.first().categories)
        assertEquals(1_797_930_000_000L, byTitle.first().newestPubMillis)

        val byAuthor = index.search("KenDBerryMD")
        assertEquals(1, byAuthor.size)
        assertEquals(8074109L, byAuthor.first().id)

        val byDescription = index.search("chronometers")
        assertEquals(1, byDescription.size)
        assertEquals(900100L, byDescription.first().id)

        val filteredCategory = index.search("design", category = "Technology")
        assertEquals(1, filteredCategory.size)
        assertEquals(900100L, filteredCategory.first().id)

        val healthCategory = index.search("", category = "Health & Fitness")
        assertEquals(1, healthCategory.size)
        assertEquals(8074109L, healthCategory.first().id)

        val single = index.getById(387129L)
        assertNotNull(single)
        assertEquals("Roman Mars", single.author)
        assertNull(index.getById(99999999L))
    }

    @Test
    fun mapsOfflineEntryToPodcastShowPreservingExistingSubscription() {
        val entry = requireNotNull(index.getById(387129L))
        val existing =
            PodcastShow(
                id = "387129",
                title = "99% Invisible",
                feedUrl = Networking.feedJsonUrl("387129"),
                catalogId = "387129",
                subscribed = true,
                subscribedAtMillis = FIXED_TIME,
                playbackSpeed = 1.5f,
            )
        val mapped = OfflineCatalogIndex.toPodcastShow(entry, Networking::feedJsonUrl, existing)
        assertEquals("387129", mapped.id)
        assertEquals("387129", mapped.catalogId)
        assertEquals("https://static.maproj.org/podcasts/v1/feeds/387129.json", mapped.feedUrl)
        assertTrue(mapped.subscribed)
        assertEquals(1.5f, mapped.playbackSpeed)
    }

    @Test
    fun handlesMissingOrCorruptDatabaseGracefully() {
        val missing = OfflineCatalogIndex(File(tempDir, "missing.db"))
        assertFalse(missing.isAvailable())
        assertEquals(0L, missing.countFeeds())
        assertTrue(missing.search("history").isEmpty())
        assertNull(OfflineCatalogIndex.verifyIndexFile(File(tempDir, "missing.db")))
    }

    private fun createBaseSearchDb(target: File) {
        SQLiteDatabase.openOrCreateDatabase(target, null).use { db ->
            db.execSQL(CREATE_FEEDS_SQL)
            db.execSQL(INSERT_FEEDS_SQL)
        }
    }

    private companion object {
        const val FIXED_TIME = 1_760_000_000_000L

        val CREATE_FEEDS_SQL =
            """
            CREATE TABLE feeds (
                id INTEGER PRIMARY KEY,
                rank INTEGER NOT NULL,
                title TEXT NOT NULL,
                author TEXT NOT NULL DEFAULT '',
                description TEXT NOT NULL DEFAULT '',
                url TEXT NOT NULL,
                image_url TEXT NOT NULL DEFAULT '',
                language TEXT NOT NULL DEFAULT '',
                categories TEXT NOT NULL DEFAULT '',
                episode_count INTEGER NOT NULL DEFAULT 0,
                newest_pub INTEGER NOT NULL DEFAULT 0,
                popularity INTEGER NOT NULL DEFAULT 0,
                itunes_id INTEGER,
                explicit INTEGER NOT NULL DEFAULT 0,
                guid TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()

        val CREATE_FTS5_SQL =
            """
            CREATE VIRTUAL TABLE feeds_fts USING fts5(
                title, author, description, categories,
                content='feeds', content_rowid='id', tokenize='porter unicode61'
            )
            """.trimIndent()

        val INSERT_FEEDS_SQL =
            """
            INSERT INTO feeds (id, rank, title, author, description, url, image_url, language,
                categories, episode_count, newest_pub, popularity)
            VALUES
                (387129, 2995, '99% Invisible', 'Roman Mars',
                 '<p>Design and architecture in everyday life.</p>',
                 'https://feeds.simplecast.com/BqbsxVfO',
                 'https://static.maproj.org/podcasts/v1/art/387129.jpg',
                 'en', 'arts, design', 853, 1797930000, 9),
                (8074109, 2, 'KenDBerryMD', 'KenDBerryMD',
                 'Evidence-based nutrition and metabolic health.',
                 'https://feeds.megaphone.fm/kendberrymd', '',
                 'en', 'education, health, fitness, society, culture', 974, 1798324620, 9),
                (900100, 42, 'Horology Weekly', 'Clara Vance',
                 'Mechanical design, escapements, and marine chronometers.',
                 'https://example.com/horology.xml', '',
                 'en', 'technology, history', 120, 1798000000, 7)
            """.trimIndent()
    }
}
