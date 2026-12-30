package com.vayunmathur.appstore.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The supported upgrade path from the floor database (v3, the database
 * first shipped in app v2.6.4): every kept migration runs in order over a
 * database shaped like that release, the columns and tables each version
 * promised appear, and the rows the 3->4 and 8->9 steps deliberately drop
 * (unverifiable / split-less cache rows) do not survive. Versions before
 * the floor are declared destructive instead of migrated.
 */
class AppDatabaseMigrationTest {

    private fun openV3(): SQLiteConnection {
        val conn = BundledSQLiteDriver().open(":memory:")
        conn.execSQL(
            "CREATE TABLE CachedAppEntity (packageName TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, targetSdk INTEGER)",
        )
        conn.execSQL("CREATE TABLE RepoEntity (url TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL)")
        conn.execSQL(
            "INSERT INTO CachedAppEntity (packageName, name) VALUES ('com.example.old', 'Old')",
        )
        conn.execSQL("INSERT INTO RepoEntity (url, name) VALUES ('https://repo.example', 'Repo')")
        return conn
    }

    private fun columns(conn: SQLiteConnection, table: String): Set<String> {
        val out = mutableSetOf<String>()
        conn.prepare("PRAGMA table_info(`$table`)").use {
            while (it.step()) out += it.getText(1)
        }
        return out
    }

    private fun tableExists(conn: SQLiteConnection, table: String): Boolean =
        conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name=?").use {
            it.bindText(1, table)
            it.step()
        }

    private fun rowCount(conn: SQLiteConnection, table: String): Int =
        conn.prepare("SELECT COUNT(*) FROM `$table`").use {
            it.step()
            it.getInt(0)
        }

    @Test
    fun `migration chain starts at the floor and pre-floor versions are destructive`() {
        assertEquals(
            listOf(3 to 4, 4 to 5, 5 to 6, 6 to 7, 7 to 8, 8 to 9, 9 to 10, 10 to 11, 11 to 12),
            AppDatabase.migrations.map { it.startVersion to it.endVersion },
        )
        assertEquals(setOf(1, 2), AppDatabase.destructiveMigrationFrom)
    }

    @Test
    fun `a floor v3 database upgrades to the v12 shape`() {
        val conn = openV3()
        runBlocking {
            for (migration in AppDatabase.migrations.sortedBy { it.startVersion }) {
                migration.migrate(conn)
            }
        }

        assertTrue(tableExists(conn, "PinnedStampEntity"))
        assertFalse(tableExists(conn, "AccrescentTrustEntity"))

        val cached = columns(conn, "CachedAppEntity")
        val expectedColumns =
            setOf(
                "targetSdk",
                "expectedSigners",
                "apkSha256",
                "license",
                "website",
                "sourceCode",
                "screenshots",
                "featureGraphic",
                "rating",
                "ratingCount",
                "installs",
                "updatedOn",
                "contentRating",
                "containsAds",
                "antiFeatures",
                "whatsNew",
                "addedTimestamp",
                "reproducible",
                "tvScreenshots",
                "requiredFeatures",
                "tvCompatible",
                "splitFiles",
                "permissions",
                "trackers",
            )
        assertTrue(cached.containsAll(expectedColumns), "columns were $cached")
        // The pre-verification rows and repo rows are dropped by 3->4, not carried over.
        assertEquals(0, rowCount(conn, "CachedAppEntity"))
        assertEquals(0, rowCount(conn, "RepoEntity"))
        conn.close()
    }

    @Test
    fun `existing v11 rows migrate cleanly to v12 with null trackers`() {
        val conn = openV3()
        runBlocking {
            AppDatabase.migrations
                .filter { it.startVersion <= 10 }
                .sortedBy { it.startVersion }
                .forEach { it.migrate(conn) }
        }
        conn.execSQL(
            "INSERT INTO CachedAppEntity (packageName, name, permissions) " +
                "VALUES ('com.example.v11', 'V11 App', 'android.permission.INTERNET')",
        )
        runBlocking {
            AppDatabase.migrations.single { it.startVersion == 11 }.migrate(conn)
        }
        assertEquals(1, rowCount(conn, "CachedAppEntity"))
        conn.prepare("SELECT trackers, permissions FROM CachedAppEntity WHERE packageName = 'com.example.v11'").use {
            assertTrue(it.step())
            assertTrue(it.isNull(0), "migrated v11 row must default trackers to NULL")
            assertEquals("android.permission.INTERNET", it.getText(1))
        }
        conn.close()
    }

    @Test
    fun `rows cached after the trust upgrade survive to v9 except the split reset`() {
        val conn = openV3()
        runBlocking {
            AppDatabase.migrations.single { it.startVersion == 3 }.migrate(conn)
        }
        // A row cached under v4 rules (post trust-upgrade) survives the
        // column-only 4->5...7->8 steps, then the 8->9 split reset drops it.
        conn.execSQL(
            "INSERT INTO CachedAppEntity (packageName, name) VALUES ('com.example.new', 'New')",
        )
        runBlocking {
            AppDatabase.migrations.filter { it.startVersion in 4..7 }
                .sortedBy { it.startVersion }
                .forEach { it.migrate(conn) }
        }
        assertEquals(1, rowCount(conn, "CachedAppEntity"))

        runBlocking {
            AppDatabase.migrations.single { it.startVersion == 8 }.migrate(conn)
        }
        assertEquals(0, rowCount(conn, "CachedAppEntity"))
        conn.close()
    }
}
