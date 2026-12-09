package com.vayunmathur.uniflix.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The exact v3 `AddonEntity` DDL Room generated before the unique index. */
private const val V3_ADDON_DDL =
    "CREATE TABLE IF NOT EXISTS `AddonEntity` (`dbId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`manifestUrl` TEXT NOT NULL, `baseUrl` TEXT NOT NULL, `addonId` TEXT NOT NULL, " +
        "`name` TEXT NOT NULL, `version` TEXT NOT NULL, `enabled` INTEGER NOT NULL, " +
        "`priority` INTEGER NOT NULL, `configJson` TEXT NOT NULL, `lastError` TEXT, " +
        "`updatedAt` INTEGER NOT NULL, `kind` TEXT NOT NULL, `jsSource` TEXT NOT NULL)"

private fun insertV3Addon(conn: SQLiteConnection, addonId: String, name: String) {
    conn.execSQL(
        "INSERT INTO AddonEntity (manifestUrl, baseUrl, addonId, name, version, enabled, " +
            "priority, configJson, lastError, updatedAt, kind, jsSource) VALUES " +
            "('https://x.example/manifest.json', 'https://x.example', '$addonId', '$name', " +
            "'1', 1, 0, '{}', NULL, 0, 'http', '')",
    )
}

/**
 * M3, raw migration: v3 -> v4 deletes duplicate addonId rows keeping the
 * lowest dbId, then the unique index rejects further duplicates.
 */
class AddonMigrationV4RawTest {
    private val conn: SQLiteConnection = BundledSQLiteDriver().open(":memory:").apply {
        execSQL(V3_ADDON_DDL)
        insertV3Addon(this, "dup.id", "Original")
        insertV3Addon(this, "dup.id", "Duplicate")
        insertV3Addon(this, "other.id", "Other")
    }

    @AfterTest fun close() = conn.close()

    private fun migration34() = UniflixDatabase.migrations.first { it.startVersion == 3 }

    @Test fun dedupesKeepingLowestDbIdAndAddsUniqueIndex() {
        assertEquals(4, migration34().endVersion)
        runBlocking { migration34().migrate(conn) }
        conn.prepare("SELECT dbId, addonId, name FROM AddonEntity ORDER BY dbId").use {
            assertTrue(it.step())
            assertEquals("dup.id", it.getText(1)); assertEquals("Original", it.getText(2))
            val keptId = it.getLong(0)
            assertTrue(it.step())
            assertEquals("other.id", it.getText(1))
            assertTrue(keptId > 0)
        }
        conn.prepare(
            "SELECT sql FROM sqlite_master WHERE type='index' AND name='index_AddonEntity_addonId'",
        ).use {
            assertTrue(it.step(), "unique index missing")
            assertTrue(it.getText(0).contains("UNIQUE"), it.getText(0))
        }
        assertFailsWith<Exception> { insertV3Addon(conn, "dup.id", "Third") }
    }

    @Test fun migrationIsTheLastRegistered() {
        assertEquals(3 to 4, UniflixDatabase.migrations.last().let { it.startVersion to it.endVersion })
    }
}

private const val V3_WATCHLIST_DDL =
    "CREATE TABLE IF NOT EXISTS `WatchlistEntry` (`key` TEXT NOT NULL, `tmdbId` INTEGER NOT NULL, " +
        "`mediaType` TEXT NOT NULL, `title` TEXT NOT NULL, `posterPath` TEXT, `addedAt` INTEGER NOT NULL, " +
        "PRIMARY KEY(`key`))"
private const val V3_CONTINUE_DDL =
    "CREATE TABLE IF NOT EXISTS `ContinueWatchingEntry` (`key` TEXT NOT NULL, `tmdbId` INTEGER NOT NULL, " +
        "`mediaType` TEXT NOT NULL, `title` TEXT NOT NULL, `posterPath` TEXT, `season` INTEGER NOT NULL, " +
        "`episode` INTEGER NOT NULL, `positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, " +
        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))"
private const val V3_USERLIST_DDL =
    "CREATE TABLE IF NOT EXISTS `UserList` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
private const val V3_USERLIST_ITEM_DDL =
    "CREATE TABLE IF NOT EXISTS `UserListItem` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`listId` INTEGER NOT NULL, `tmdbId` INTEGER NOT NULL, `mediaType` TEXT NOT NULL, " +
        "`title` TEXT NOT NULL, `posterPath` TEXT, `position` INTEGER NOT NULL)"
private const val V3_NOTE_DDL =
    "CREATE TABLE IF NOT EXISTS `TitleNote` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`tmdbId` INTEGER NOT NULL, `mediaType` TEXT NOT NULL, `body` TEXT NOT NULL, " +
        "`score` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)"

/**
 * M3 through Room itself on a real v3 file with duplicate addon rows, so
 * Room's schema validation runs against the migrated table.
 */
@RunWith(RobolectricTestRunner::class)
class AddonMigrationV4RoomTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val name = "uniflix-addon-migration-test.db"

    @AfterTest fun cleanup() { ctx.deleteDatabase(name) }

    @Test fun roomOpensV3FileWithDuplicatesMigratesAndValidates() = runTest {
        ctx.deleteDatabase(name)
        val path = ctx.getDatabasePath(name)
        path.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).apply {
            execSQL(V3_ADDON_DDL); execSQL(V3_WATCHLIST_DDL); execSQL(V3_CONTINUE_DDL)
            execSQL(V3_USERLIST_DDL); execSQL(V3_USERLIST_ITEM_DDL); execSQL(V3_NOTE_DDL)
            execSQL(
                "INSERT INTO AddonEntity (manifestUrl, baseUrl, addonId, name, version, enabled, " +
                    "priority, configJson, updatedAt, kind, jsSource) VALUES " +
                    "('https://x.example/manifest.json', 'https://x.example', 'dup.id', " +
                    "'Original', '1', 1, 0, '{}', 0, 'http', '')",
            )
            execSQL(
                "INSERT INTO AddonEntity (manifestUrl, baseUrl, addonId, name, version, enabled, " +
                    "priority, configJson, updatedAt, kind, jsSource) VALUES " +
                    "('https://y.example/manifest.json', 'https://y.example', 'dup.id', " +
                    "'Duplicate', '1', 1, 1, '{}', 0, 'http', '')",
            )
            version = 3
            close()
        }
        val db = Room.databaseBuilder(ctx, UniflixDatabase::class.java, name)
            .addMigrations(*UniflixDatabase.migrations.toTypedArray())
            .allowMainThreadQueries().build()
        try {
            val addons = db.addonDao().observeAllOrdered().first()
            assertEquals(listOf("Original"), addons.map { it.name })
            // The unique index holds through the DAO: a concurrent-style
            // duplicate install updates the one row instead of adding one.
            val result = db.addonDao().installOrUpdate(
                AddonEntity(
                    manifestUrl = "https://x.example/manifest.json",
                    baseUrl = "https://x.example", addonId = "dup.id",
                    name = "Renamed", version = "2",
                ),
            )
            assertEquals(false, result.created)
            assertEquals(1, db.addonDao().count())
            assertEquals("Renamed", db.addonDao().getByAddonId("dup.id")?.name)
        } finally {
            db.close()
        }
    }
}

/** M3: concurrent installs of one plugin id produce exactly one row. */
@RunWith(RobolectricTestRunner::class)
class AddonInstallRaceTest {
    @Test fun concurrentInstallsOfOnePluginYieldOneRow() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao = db.addonDao()
            val entity = AddonEntity(
                manifestUrl = "js:race.one", baseUrl = "", addonId = "race.one",
                name = "Race", kind = "js", jsSource = "// race",
            )
            val deferred = mutableListOf<Deferred<AddonInstallResult>>()
            kotlinx.coroutines.coroutineScope {
                for (i in 1..8) {
                    deferred += async { dao.installOrUpdate(entity.copy(name = "Race $i")) }
                }
            }
            val results = deferred.map { it.await() }
            assertEquals(1, dao.count())
            assertEquals(1, results.count { it.created })
            assertEquals(1, results.map { it.dbId }.distinct().size)
        } finally {
            db.close()
        }
    }
}
