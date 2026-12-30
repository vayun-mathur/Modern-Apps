package com.vayunmathur.library.room

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.databases
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SqlCipherTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() {
        FakeAndroidKeyStore.install()
        DatabaseHelper(context).deleteKey()
    }

    @AfterTest
    fun tearDown() {
        databases.values.forEach { runCatching { it.close() } }
        databases.clear()
        DatabaseHelper(context).deleteKey()
    }

    @Test
    fun `needsMigration returns false for missing, empty, plaintext, and directory paths`() {
        val dir = File(context.cacheDir, "needs-mig-test").apply { mkdirs() }
        try {
            assertFalse(SqlCipherMigrator.needsMigration(File(dir, "missing.db")))
            assertFalse(SqlCipherMigrator.needsMigration(File(dir, "empty.db").apply { writeBytes(ByteArray(0)) }))
            assertFalse(
                SqlCipherMigrator.needsMigration(
                    File(dir, "plain.db").apply {
                        writeBytes("SQLite format 3\u0000".toByteArray(Charsets.UTF_8) + ByteArray(64))
                    },
                ),
            )
            assertFalse(SqlCipherMigrator.needsMigration(File(dir, "subdir.db").apply { mkdir() }))
            assertTrue(
                SqlCipherMigrator.needsMigration(
                    File(dir, "enc.db").apply { writeBytes(ByteArray(4096) { 0x33 }) },
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `buildDatabase auto-migrates a real SQLCipher v4 DB via cached raw key and clears cache`() {
        val dbName = "auto-migrate-raw-key-db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        SqlCipherMigrator.deleteWithSidecars(dbFile)
        requireNotNull(javaClass.classLoader?.getResourceAsStream("sqlcipher_fixtures/raw_key.db")).use { input ->
            dbFile.outputStream().use { input.copyTo(it) }
        }
        try {
            val helper = DatabaseHelper(context)
            helper.storePassphrase("raw-key-test-passphrase==")
            val salt = ByteArray(16) { it.toByte() }
            val rawKey = deriveSqlCipherV4Key("raw-key-test-passphrase==", salt)
            helper.storeCachedRawKey(dbName, salt.toLowerHex(), rawKey)

            val db = context.buildDatabaseUncached(PlainDatabase::class.java, dbName = dbName)
            db.close()

            assertTrue(SqlCipherV4Decryptor.isPlaintextSqlite(dbFile))
            assertNull(
                helper.getCachedRawKey(dbName, salt.toLowerHex()),
                "cached SQLCipher raw key should be cleared after successful migration",
            )
            android.database.sqlite.SQLiteDatabase
                .openDatabase(
                    dbFile.path,
                    null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
                ).use { sqlite ->
                    sqlite.rawQuery("SELECT COUNT(*) FROM vault", null).use { c ->
                        assertTrue(c.moveToFirst())
                        assertEquals(40L, c.getLong(0))
                    }
                }
        } finally {
            SqlCipherMigrator.deleteWithSidecars(dbFile)
        }
    }
}
