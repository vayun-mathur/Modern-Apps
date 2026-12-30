package com.vayunmathur.library.room

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SqlCipherDbCodecTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun copyFixture(
        name: String,
        dest: File,
    ) {
        dest.parentFile?.mkdirs()
        requireNotNull(javaClass.classLoader?.getResourceAsStream("sqlcipher_fixtures/$name")) {
            "Missing sqlcipher_fixtures/$name"
        }.use { input -> dest.outputStream().use { input.copyTo(it) } }
    }

    @Test
    fun `export then import round-trips a plaintext SQLite database cleanly`() {
        val dbFile = context.getDatabasePath("codec-roundtrip-db")
        dbFile.parentFile?.mkdirs()
        SqlCipherMigrator.deleteWithSidecars(dbFile)
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("CREATE TABLE Note (id INTEGER PRIMARY KEY, body TEXT)")
            db.execSQL("INSERT INTO Note VALUES (1, 'hello-backup')")
        }
        val exported = File(context.cacheDir, "nested/deep/export.db")
        try {
            SqlCipherDbCodec.exportDatabase(context, "codec-roundtrip-db", "", exported)
            assertTrue(exported.exists())
            assertTrue(SqlCipherV4Decryptor.isPlaintextSqlite(exported))

            // Overwrite live DB with a different row, then restore from backup.
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("DELETE FROM Note")
                db.execSQL("INSERT INTO Note VALUES (2, 'overwritten')")
            }
            SqlCipherDbCodec.importDatabase(context, "codec-roundtrip-db", "", exported)

            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT body FROM Note WHERE id = 1", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("hello-backup", c.getString(0))
                }
            }
        } finally {
            SqlCipherMigrator.deleteWithSidecars(dbFile)
            exported.delete()
        }
    }

    @Test
    fun `importDatabase transparently decrypts an older SQLCipher v4 encrypted backup`() {
        val dbFile = context.getDatabasePath("codec-legacy-restore-db")
        SqlCipherMigrator.deleteWithSidecars(dbFile)
        val legacyBackup = File(context.cacheDir, "legacy-sqlcipher.db")
        copyFixture("basic_passphrase.db", legacyBackup)
        try {
            SqlCipherDbCodec.importDatabase(
                context,
                "codec-legacy-restore-db",
                "correct-horse-battery-staple-42",
                legacyBackup,
            )
            assertTrue(SqlCipherV4Decryptor.isPlaintextSqlite(dbFile))
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT v FROM meta WHERE k = 'format'", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("sqlcipher-4.22.0", c.getString(0))
                }
            }
        } finally {
            SqlCipherMigrator.deleteWithSidecars(dbFile)
            legacyBackup.delete()
        }
    }

    @Test
    fun `exportDatabase transparently decrypts an unmigrated SQLCipher v4 live DB`() {
        val dbFile = context.getDatabasePath("codec-unmigrated-export-db")
        SqlCipherMigrator.deleteWithSidecars(dbFile)
        copyFixture("basic_passphrase.db", dbFile)
        val exported = File(context.cacheDir, "exported-from-legacy.db")
        try {
            SqlCipherDbCodec.exportDatabase(
                context,
                "codec-unmigrated-export-db",
                "correct-horse-battery-staple-42",
                exported,
            )
            assertTrue(SqlCipherV4Decryptor.isPlaintextSqlite(exported))
            SQLiteDatabase.openDatabase(exported.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT COUNT(*) FROM items", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(60L, c.getLong(0))
                }
            }
        } finally {
            SqlCipherMigrator.deleteWithSidecars(dbFile)
            exported.delete()
        }
    }

    @Test
    fun `corrupt input leaves the live database and sidecars untouched`() {
        val dbFile = context.getDatabasePath("corrupt-target-db")
        dbFile.parentFile?.mkdirs()
        val liveBytes = ByteArray(64) { 7 }
        dbFile.writeBytes(liveBytes)
        val wal = File("${dbFile.path}-wal").apply { writeBytes(byteArrayOf(2)) }
        val shm = File("${dbFile.path}-shm").apply { writeBytes(byteArrayOf(3)) }
        val journal = File("${dbFile.path}-journal").apply { writeBytes(byteArrayOf(4)) }
        val input = File(context.cacheDir, "corrupt-plaintext.db")
        input.writeBytes(ByteArray(64) { 0x55 })
        try {
            assertFailsWith<java.io.IOException> {
                SqlCipherDbCodec.importDatabase(context, "corrupt-target-db", "pw", input)
            }
            assertContentEquals(liveBytes, dbFile.readBytes())
            assertContentEquals(byteArrayOf(2), wal.readBytes())
            assertContentEquals(byteArrayOf(3), shm.readBytes())
            assertContentEquals(byteArrayOf(4), journal.readBytes())
            val leftovers =
                dbFile.parentFile
                    ?.listFiles()
                    ?.filter { it.name.contains(".import-") || it.name.contains(".bak-") }
                    .orEmpty()
            assertTrue(leftovers.isEmpty(), "leftover swap files: $leftovers")
        } finally {
            dbFile.delete()
            wal.delete()
            shm.delete()
            journal.delete()
            input.delete()
        }
    }

    @Test
    fun `missing input leaves the live database untouched`() {
        val dbFile = context.getDatabasePath("missing-input-db")
        dbFile.parentFile?.mkdirs()
        dbFile.writeBytes(byteArrayOf(8, 8, 8))
        val input = File(context.cacheDir, "does-not-exist-plaintext.db")
        if (input.exists()) input.delete()
        try {
            assertFailsWith<java.io.IOException> {
                SqlCipherDbCodec.importDatabase(context, "missing-input-db", "pw", input)
            }
            assertContentEquals(byteArrayOf(8, 8, 8), dbFile.readBytes())
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `exporting a database that does not exist writes nothing`() {
        val output = File(context.cacheDir, "export-should-not-exist.db")
        if (output.exists()) output.delete()
        SqlCipherDbCodec.exportDatabase(context, "no-such-db-xyz", "pw", output)
        assertFalse(output.exists(), "a missing source must not produce an export file")
        assertFalse(context.getDatabasePath("no-such-db-xyz").exists())
    }

    @Test
    fun `swapDatabaseIntoPlace rolls back live file when temp is missing`() {
        val dir = File(context.cacheDir, "swap-rollback-test").apply { mkdirs() }
        val live = File(dir, "app.db").apply { writeBytes("plain-db".toByteArray()) }
        val wal = File("${live.path}-wal").apply { writeBytes("wal-bytes".toByteArray()) }
        val missingTemp = File(dir, "app.db.tmp").apply { delete() }
        try {
            assertFailsWith<java.io.IOException> {
                SqlCipherMigrator.swapDatabaseIntoPlace(missingTemp, live)
            }
            assertTrue(live.exists(), "original database must be restored on failed swap")
            assertEquals("plain-db", live.readText())
            assertEquals("wal-bytes", wal.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `swapDatabaseIntoPlace replaces live file and removes stale sidecars`() {
        val dir = File(context.cacheDir, "swap-ok-test").apply { mkdirs() }
        val live = File(dir, "app.db").apply { writeBytes("old-db".toByteArray()) }
        val wal = File("${live.path}-wal").apply { writeBytes("old-wal".toByteArray()) }
        val temp = File(dir, "app.db.tmp").apply { writeBytes("migrated-db".toByteArray()) }
        try {
            SqlCipherMigrator.swapDatabaseIntoPlace(temp, live)
            assertEquals("migrated-db", live.readText())
            assertFalse(wal.exists(), "old encrypted WAL sidecar must be removed")
            assertFalse(temp.exists(), "temp file must be moved into place")
        } finally {
            dir.deleteRecursively()
        }
    }
}
