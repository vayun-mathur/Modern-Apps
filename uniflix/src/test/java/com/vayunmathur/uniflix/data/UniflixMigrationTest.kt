package com.vayunmathur.uniflix.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val V2_ADDON_DDL =
    "CREATE TABLE IF NOT EXISTS AddonEntity (" +
        "dbId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "manifestUrl TEXT NOT NULL, baseUrl TEXT NOT NULL, addonId TEXT NOT NULL, " +
        "name TEXT NOT NULL, version TEXT NOT NULL, enabled INTEGER NOT NULL, " +
        "priority INTEGER NOT NULL, configJson TEXT NOT NULL, lastError TEXT, " +
        "updatedAt INTEGER NOT NULL)"

/** The shipped (broken) 1->2 shape: kind/jsSource were already present at v2. */
private const val LEGACY_V2_ADDON_DDL =
    "CREATE TABLE IF NOT EXISTS AddonEntity (" +
        "dbId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "manifestUrl TEXT NOT NULL, baseUrl TEXT NOT NULL, addonId TEXT NOT NULL, " +
        "name TEXT NOT NULL, version TEXT NOT NULL, enabled INTEGER NOT NULL, " +
        "priority INTEGER NOT NULL, configJson TEXT NOT NULL, lastError TEXT, " +
        "updatedAt INTEGER NOT NULL, " +
        "kind TEXT NOT NULL DEFAULT 'http', jsSource TEXT NOT NULL DEFAULT '')"

private const val INSERT_ADDON =
    "INSERT INTO AddonEntity (manifestUrl, baseUrl, addonId, name, version, enabled, priority, configJson, lastError, updatedAt) " +
        "VALUES ('https://a.example/manifest.json', 'https://a.example', 'a', 'A', '1', 1, 0, '{}', NULL, 7)"

/**
 * Migration chain 1->2->3 over raw SQLite (repo pattern: notes'
 * NoteTagsMigrationTest). The shipped chain crashed for anyone crossing
 * both migrations because 1->2 created kind/jsSource and 2->3 added them
 * again; these tests pin the composable, already-upgraded-tolerant chain.
 */
class UniflixMigrationTest {
    private val conn: SQLiteConnection = BundledSQLiteDriver().open(":memory:")

    @AfterTest fun close() = conn.close()

    private fun columns(table: String = "AddonEntity"): List<String> {
        val out = mutableListOf<String>()
        conn.prepare("PRAGMA table_info(`$table`)").use {
            while (it.step()) out += it.getText(1)
        }
        return out
    }

    private fun migrate(index: Int) = runBlocking { UniflixDatabase.migrations[index].migrate(conn) }

    @Test fun migrationVersionsAreOneToTwoThenTwoToThree() {
        assertEquals(
            listOf(1 to 2, 2 to 3, 3 to 4),
            UniflixDatabase.migrations.map { it.startVersion to it.endVersion },
        )
    }

    @Test fun oneToTwoCreatesV2ShapeWithoutKindOrJsSource() {
        migrate(0)
        val cols = columns()
        assertTrue("dbId" in cols && "manifestUrl" in cols, cols.toString())
        assertFalse("kind" in cols, "1->2 must not create kind: $cols")
        assertFalse("jsSource" in cols, "1->2 must not create jsSource: $cols")
    }

    @Test fun twoToThreeAddsKindAndJsSourceWithDefaults() {
        conn.execSQL(V2_ADDON_DDL)
        conn.execSQL(INSERT_ADDON)
        migrate(1)
        val cols = columns()
        assertTrue("kind" in cols && "jsSource" in cols, cols.toString())
        conn.prepare("SELECT kind, jsSource FROM AddonEntity").use {
            assertTrue(it.step())
            assertEquals("http", it.getText(0))
            assertEquals("", it.getText(1))
        }
    }

    @Test fun oneToThreeCrossingBothMigrationsDoesNotCrash() {
        migrate(0)
        migrate(1)
        val cols = columns()
        assertEquals(1, cols.count { it == "kind" })
        assertEquals(1, cols.count { it == "jsSource" })
    }

    @Test fun twoToThreeToleratesLegacyTableThatAlreadyHasColumns() {
        // A device upgraded by the shipped 1->2 already has the columns at
        // v2; running 2->3 must be a no-op, not a duplicate-column crash.
        conn.execSQL(LEGACY_V2_ADDON_DDL)
        conn.execSQL(INSERT_ADDON)
        migrate(1)
        migrate(1)
        val cols = columns()
        assertEquals(1, cols.count { it == "kind" })
        assertEquals(1, cols.count { it == "jsSource" })
        conn.prepare("SELECT kind, jsSource, name FROM AddonEntity").use {
            assertTrue(it.step())
            assertEquals("http", it.getText(0))
            assertEquals("", it.getText(1))
            assertEquals("A", it.getText(2))
        }
    }
}
