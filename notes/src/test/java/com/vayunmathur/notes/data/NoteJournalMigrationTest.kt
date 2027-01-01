package com.vayunmathur.notes.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Exact v4 `Note` DDL Room generated before journalDate existed (#643). */
private const val V4_NOTE_DDL =
    "CREATE TABLE IF NOT EXISTS `Note` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`title` TEXT NOT NULL, `content` TEXT NOT NULL, `position` REAL NOT NULL, `blocks` TEXT, " +
        "`syncId` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `tags` TEXT NOT NULL)"

private const val V4_SNAPSHOT_DDL =
    "CREATE TABLE IF NOT EXISTS `SyncSnapshot` (`syncId` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
        "`contentHash` TEXT NOT NULL, `localUpdatedAt` INTEGER NOT NULL, `remoteModified` INTEGER NOT NULL, " +
        "`lastSyncedAt` INTEGER NOT NULL, PRIMARY KEY(`syncId`))"

/**
 * v4 -> v5 (#643) on raw SQLite: [NoteDatabase.MIGRATION_4_5] adds nullable
 * `journalDate` + unique `index_Note_journalDate`, preserves all existing notes
 * with `journalDate = NULL`, allows multiple regular notes, and rejects duplicate
 * non-null `journalDate` values.
 */
class NoteJournalMigrationTest {
    private val conn: SQLiteConnection =
        BundledSQLiteDriver().open(":memory:").apply {
            execSQL(V4_NOTE_DDL)
            execSQL(V4_SNAPSHOT_DDL)
            execSQL(
                "INSERT INTO Note (title, content, position, blocks, syncId, updatedAt, deleted, tags) VALUES " +
                    "('Note A', 'body a', 1.0, NULL, 'sync-a', 100, 0, '[\"work\"]'), " +
                    "('Note B', 'body b', 2.0, NULL, 'sync-b', 200, 0, '[]')",
            )
        }

    @AfterTest fun close() = conn.close()

    @Test fun addsNullableJournalDateColumnAndUniqueIndex() {
        runBlocking { NoteDatabase.MIGRATION_4_5.migrate(conn) }

        conn.prepare("PRAGMA table_info(`Note`)").use {
            var found = false
            while (it.step()) {
                if (it.getText(1) == "journalDate") {
                    found = true
                    assertEquals("TEXT", it.getText(2))
                    assertEquals(0L, it.getLong(3), "journalDate must be nullable")
                }
            }
            assertTrue(found, "journalDate column missing")
        }

        // Existing rows survive with journalDate = NULL.
        conn.prepare("SELECT title, journalDate, tags FROM Note ORDER BY id").use {
            assertTrue(it.step())
            assertEquals("Note A", it.getText(0))
            assertTrue(it.isNull(1))
            assertEquals("""["work"]""", it.getText(2))
            assertTrue(it.step())
            assertEquals("Note B", it.getText(0))
            assertTrue(it.isNull(1))
        }

        // Inserting a journal row succeeds, and a duplicate non-null journalDate is rejected.
        conn.execSQL(
            "INSERT INTO Note (title, content, position, blocks, syncId, updatedAt, deleted, tags, journalDate) " +
                "VALUES ('Day 1', 'entry', 0.0, NULL, 'sync-j1', 300, 0, '[]', '2027-01-01')",
        )
        assertFailsWith<SQLiteException> {
            conn.execSQL(
                "INSERT INTO Note (title, content, position, blocks, syncId, updatedAt, deleted, tags, journalDate) " +
                    "VALUES ('Dup', 'entry', 0.0, NULL, 'sync-j2', 400, 0, '[]', '2027-01-01')",
            )
        }
    }

    @Test fun isRegisteredAsLastMigrationAndBumpsToFive() {
        val last = NoteDatabase.migrations.last()
        assertEquals(4 to 5, last.startVersion to last.endVersion)
        assertTrue(last === NoteDatabase.MIGRATION_4_5)
    }
}

/**
 * Full Room upgrade from a real v4 SQLite file to v5: validates Room schema parity,
 * verifies existing notes survive with `journalDate = null`, and verifies journal
 * entries stay strictly separated from regular Notes queries.
 */
@RunWith(RobolectricTestRunner::class)
class NoteJournalRoomMigrationTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val name = "notes-journal-migration-test.db"

    @AfterTest fun cleanup() {
        ctx.deleteDatabase(name)
    }

    @Test fun roomOpensV4FileMigratesValidatesAndSeparatesJournalEntries() =
        runTest {
            ctx.deleteDatabase(name)
            val path = ctx.getDatabasePath(name)
            path.parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(path, null).apply {
                execSQL(V4_NOTE_DDL)
                execSQL(V4_SNAPSHOT_DDL)
                execSQL(
                    "INSERT INTO Note (title, content, position, blocks, syncId, updatedAt, deleted, tags) " +
                        "VALUES ('Legacy Note', 'still here', 1.0, NULL, 'sync-legacy', 555, 0, '[\"personal\"]')",
                )
                version = 4
                close()
            }

            val db =
                Room
                    .databaseBuilder(ctx, NoteDatabase::class.java, name)
                    .addMigrations(*NoteDatabase.migrations.toTypedArray())
                    .allowMainThreadQueries()
                    .build()
            try {
                val dao = db.noteDao()
                val legacy = dao.getBySyncId("sync-legacy")
                assertNotNull(legacy)
                assertEquals("Legacy Note", legacy.title)
                assertEquals(listOf("personal"), legacy.tags)
                assertNull(legacy.journalDate)
                assertEquals(555L, legacy.updatedAt)

                // Insert a daily journal entry and verify regular Notes queries exclude it.
                dao.upsert(
                    Note(
                        title = "Jan 1 Reflection",
                        content = "Started the year strong.",
                        syncId = "sync-journal-1",
                        journalDate = "2027-01-01",
                    ),
                )
                assertEquals(listOf("Legacy Note"), dao.getAll().map { it.title })
                assertEquals(listOf("Legacy Note"), dao.getAllFlow().first().map { it.title })

                // Journal queries return only the journal entry.
                val loaded = dao.getByJournalDateFlow("2027-01-01").first()
                assertNotNull(loaded)
                assertEquals("Jan 1 Reflection", loaded.title)
                assertEquals("2027-01-01", loaded.journalDate)
                assertEquals(listOf("2027-01-01"), dao.getJournalDatesFlow().first())
                assertNull(dao.getByJournalDateFlow("2026-12-31").first())
            } finally {
                db.close()
                SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use {
                    assertEquals(5, it.version)
                }
                File(path.path + "-wal").delete()
                File(path.path + "-shm").delete()
            }
        }
}
