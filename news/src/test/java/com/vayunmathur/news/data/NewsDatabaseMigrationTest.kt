package com.vayunmathur.news.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies [NewsDatabase] migrations against real SQLite files, including
 * Migration 5→6 secondary indices on `CachedArticle` and query plans for
 * feed/bookmark ordering.
 */
@RunWith(RobolectricTestRunner::class)
class NewsDatabaseMigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    private class FrameworkConnection(
        private val db: SQLiteDatabase,
    ) : SQLiteConnection {
        override fun prepare(sql: String): SQLiteStatement = FrameworkStatement(db, sql)

        override fun inTransaction(): Boolean = db.inTransaction()

        override fun close() = db.close()
    }

    private class FrameworkStatement(
        private val db: SQLiteDatabase,
        private val sql: String,
    ) : SQLiteStatement {
        override fun step(): Boolean {
            db.execSQL(sql)
            return false
        }

        override fun bindBlob(
            index: Int,
            value: ByteArray,
        ) = Unit

        override fun bindDouble(
            index: Int,
            value: Double,
        ) = Unit

        override fun bindLong(
            index: Int,
            value: Long,
        ) = Unit

        override fun bindText(
            index: Int,
            value: String,
        ) = Unit

        override fun bindNull(index: Int) = Unit

        override fun getBlob(index: Int): ByteArray = throw UnsupportedOperationException()

        override fun getDouble(index: Int): Double = throw UnsupportedOperationException()

        override fun getLong(index: Int): Long = throw UnsupportedOperationException()

        override fun getText(index: Int): String = throw UnsupportedOperationException()

        override fun isNull(index: Int): Boolean = throw UnsupportedOperationException()

        override fun getColumnCount(): Int = 0

        override fun getColumnName(index: Int): String = throw UnsupportedOperationException()

        override fun getColumnType(index: Int): Int = throw UnsupportedOperationException()

        override fun reset() = Unit

        override fun clearBindings() = Unit

        override fun close() = Unit
    }

    @Test
    fun migrationChainSpansVersion1To7WithoutGaps() {
        val sorted = NewsDatabase.migrations.sortedBy { it.startVersion }
        assertEquals(1, sorted.first().startVersion)
        assertEquals(7, sorted.last().endVersion)
        for (i in 0 until sorted.size - 1) {
            assertEquals(
                sorted[i].endVersion,
                sorted[i + 1].startVersion,
                "gap after version ${sorted[i].endVersion}",
            )
        }
    }

    @Test
    fun migration5To6CreatesIndicesPreservesRowsAndAvoidsTempSort() {
        val file = File(context.cacheDir, "news-migration-5-6.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            raw.execSQL(
                "CREATE TABLE IF NOT EXISTS `CachedArticle` (" +
                    "`url` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                    "`publishedAtMillis` INTEGER NOT NULL, `imageUrl` TEXT, `keywords` TEXT NOT NULL, " +
                    "`fetchedAtMillis` INTEGER NOT NULL, `bookmarked` INTEGER NOT NULL, " +
                    "`storyId` TEXT, `storyOneLiner` TEXT, `storyTitle` TEXT, " +
                    "`topics` TEXT NOT NULL, `storyIndependent` INTEGER, `language` TEXT, " +
                    "PRIMARY KEY(`url`))",
            )
            raw.execSQL(
                "INSERT INTO `CachedArticle` " +
                    "(`url`, `sourceId`, `title`, `publishedAtMillis`, `keywords`, `fetchedAtMillis`, " +
                    "`bookmarked`, `topics`, `language`) VALUES " +
                    "('https://example.com/1', 'bbc', 'Older', 1700000000000, '', 1700000100000, 0, '', 'en'), " +
                    "('https://example.com/2', 'bbc', 'Saved', 1700000200000, '', 1700000300000, 1, '', 'en')",
            )

            val connection = FrameworkConnection(raw)
            runBlocking {
                NewsDatabase.migrations
                    .single { it.startVersion == 5 && it.endVersion == 6 }
                    .migrate(connection)
            }

            val indices = mutableSetOf<String>()
            raw.rawQuery("SELECT name FROM sqlite_master WHERE type='index'", null).use { cursor ->
                while (cursor.moveToNext()) indices.add(cursor.getString(0))
            }
            assertTrue("index_CachedArticle_publishedAtMillis" in indices, "missing feed index: $indices")
            assertTrue(
                "index_CachedArticle_bookmarked_publishedAtMillis" in indices,
                "missing bookmarked index: $indices",
            )

            val feedIndexCols = indexColumns(raw, "index_CachedArticle_publishedAtMillis")
            assertEquals(listOf("publishedAtMillis"), feedIndexCols)

            val savedIndexCols = indexColumns(raw, "index_CachedArticle_bookmarked_publishedAtMillis")
            assertEquals(listOf("bookmarked", "publishedAtMillis"), savedIndexCols)

            val feedPlan =
                explainQueryPlan(raw, "SELECT * FROM CachedArticle ORDER BY publishedAtMillis DESC")
            assertTrue(
                feedPlan.any { "index_CachedArticle_publishedAtMillis" in it },
                "expected feed query to scan publishedAtMillis index, got $feedPlan",
            )
            assertFalse(
                feedPlan.any { "USE TEMP B-TREE FOR ORDER BY" in it },
                "expected feed query to avoid temp B-tree sort, got $feedPlan",
            )

            val savedPlan =
                explainQueryPlan(
                    raw,
                    "SELECT * FROM CachedArticle WHERE bookmarked = 1 ORDER BY publishedAtMillis DESC",
                )
            assertTrue(
                savedPlan.any { "index_CachedArticle_bookmarked_publishedAtMillis" in it },
                "expected bookmark query to use composite index, got $savedPlan",
            )
            assertFalse(
                savedPlan.any { "USE TEMP B-TREE FOR ORDER BY" in it },
                "expected bookmark query to avoid temp B-tree sort, got $savedPlan",
            )

            val titles = mutableListOf<String>()
            raw.rawQuery("SELECT title FROM CachedArticle ORDER BY publishedAtMillis DESC", null).use { cursor ->
                while (cursor.moveToNext()) titles.add(cursor.getString(0))
            }
            assertEquals(listOf("Saved", "Older"), titles)
        } finally {
            raw.close()
            file.delete()
        }
    }

    @Test
    fun fullMigrationChain1To6UpgradesCleanlyAndKeepsRows() {
        val file = File(context.cacheDir, "news-migration-1-6.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            raw.execSQL(
                "CREATE TABLE IF NOT EXISTS `CachedArticle` (" +
                    "`url` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                    "`publishedAtMillis` INTEGER NOT NULL, `imageUrl` TEXT, `keywords` TEXT NOT NULL, " +
                    "`fetchedAtMillis` INTEGER NOT NULL, `bookmarked` INTEGER NOT NULL, PRIMARY KEY(`url`))",
            )
            raw.execSQL(
                "INSERT INTO `CachedArticle` " +
                    "(`url`, `sourceId`, `title`, `publishedAtMillis`, `keywords`, `fetchedAtMillis`, `bookmarked`) " +
                    "VALUES ('https://example.com/v1', 'bbc', 'V1 Article', 1700000000000, '', 1700000100000, 1)",
            )

            val connection = FrameworkConnection(raw)
            runBlocking {
                NewsDatabase.migrations
                    .sortedBy { it.startVersion }
                    .forEach { it.migrate(connection) }
            }

            raw
                .rawQuery(
                    "SELECT title, topics, language FROM CachedArticle WHERE url = 'https://example.com/v1'",
                    null,
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("V1 Article", cursor.getString(0))
                    assertEquals("", cursor.getString(1))
                    assertTrue(cursor.isNull(2))
                }

            // Migration 6 -> 7 created the sourceId index and populated CachedArticleFts.
            assertEquals(
                listOf("sourceId", "publishedAtMillis"),
                indexColumns(raw, "index_CachedArticle_sourceId_publishedAtMillis"),
            )
            raw
                .rawQuery(
                    "SELECT CachedArticle.url FROM CachedArticle " +
                        "JOIN CachedArticleFts ON CachedArticle.rowid = CachedArticleFts.rowid " +
                        "WHERE CachedArticleFts MATCH 'article*'",
                    null,
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst(), "FTS rebuild must index pre-existing rows")
                    assertEquals("https://example.com/v1", cursor.getString(0))
                }
        } finally {
            raw.close()
            file.delete()
        }
    }

    private fun indexColumns(
        db: SQLiteDatabase,
        indexName: String,
    ): List<String> {
        val cols = mutableListOf<String>()
        db.rawQuery("PRAGMA index_info(`$indexName`)", null).use { cursor ->
            while (cursor.moveToNext()) cols.add(cursor.getString(2))
        }
        return cols
    }

    private fun explainQueryPlan(
        db: SQLiteDatabase,
        sql: String,
    ): List<String> {
        val lines = mutableListOf<String>()
        db.rawQuery("EXPLAIN QUERY PLAN $sql", null).use { cursor ->
            val detailCol = cursor.getColumnIndex("detail").takeIf { it >= 0 } ?: (cursor.columnCount - 1)
            while (cursor.moveToNext()) lines.add(cursor.getString(detailCol))
        }
        return lines
    }
}
