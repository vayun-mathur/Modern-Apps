package com.vayunmathur.library.room

import android.content.Context
import androidx.room3.DatabaseConfiguration
import androidx.room3.MultipleConnection
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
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
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SqlCipherRawKeyTest {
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
    fun `deriveSqlCipherV4Key matches RFC 2898 PBKDF2-HMAC-SHA512 at 256000 iterations`() {
        val salt = ByteArray(16) { it.toByte() }
        val derived = deriveSqlCipherV4Key("test-passphrase-base64==", salt)
        assertEquals(32, derived.size)
        assertEquals(
            "e373d2f15d9b1387d91480d8f0bbc8d7e23d5a981e6c43ef556f3f0bf6376474",
            derived.toLowerHex(),
        )
    }

    @Test
    fun `deriveSqlCipherV4Key matches UTF-8 PBKDF2 for non-ASCII passphrases and agrees with ASCII path`() {
        val salt = ByteArray(16) { it.toByte() }
        val nonAscii = deriveSqlCipherV4Key("caf\u00e9-\uD83D\uDD11", salt, iterations = 1_000)
        assertEquals(
            "d218eb3144975440dfcbbe39ad10ffd7b78ca4c0573ced6ac1eedc37d1f433c7",
            nonAscii.toLowerHex(),
        )

        val asciiViaJca = deriveSqlCipherV4Key("ascii-key-check", salt, iterations = 500)
        val asciiViaMac =
            derivePbkdf2HmacSha512Utf8(
                "ascii-key-check".toByteArray(Charsets.UTF_8),
                salt,
                iterations = 500,
            )
        assertContentEquals(asciiViaJca, asciiViaMac)
    }

    @Test
    fun `readSqlCipherHeaderSalt classifies new, encrypted, plaintext, short, and directory files`() {
        val dir = File(context.cacheDir, "raw-key-header-test").apply { mkdirs() }
        try {
            val missing = File(dir, "missing.db").apply { delete() }
            assertIs<HeaderSaltResult.NewDatabase>(readSqlCipherHeaderSalt(missing))

            val empty = File(dir, "empty.db").apply { writeBytes(ByteArray(0)) }
            assertIs<HeaderSaltResult.NewDatabase>(readSqlCipherHeaderSalt(empty))

            val short = File(dir, "short.db").apply { writeBytes(ByteArray(15) { 4 }) }
            assertIs<HeaderSaltResult.Unusable>(readSqlCipherHeaderSalt(short))

            val plaintext =
                File(dir, "plain.db").apply {
                    writeBytes("SQLite format 3\u0000".toByteArray(Charsets.UTF_8) + ByteArray(48))
                }
            assertIs<HeaderSaltResult.Unusable>(readSqlCipherHeaderSalt(plaintext))

            val subdir = File(dir, "subdir.db").apply { mkdir() }
            assertIs<HeaderSaltResult.Unusable>(readSqlCipherHeaderSalt(subdir))

            val expectedSalt = ByteArray(16) { (it * 11 + 5).toByte() }
            val encrypted =
                File(dir, "enc.db").apply {
                    writeBytes(expectedSalt + ByteArray(48) { 0x5A })
                }
            val result = assertIs<HeaderSaltResult.ExistingSalt>(readSqlCipherHeaderSalt(encrypted))
            assertContentEquals(expectedSalt, result.salt)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `buildDatabase configures AndroidSQLiteDriver with multi-connection WAL pool`() {
        val dbName = "builder-framework-driver-db"
        val db = context.buildDatabaseUncached(TestDatabase::class.java, dbName = dbName)
        try {
            val config = roomConfiguration(db)
            assertIs<AndroidSQLiteDriver>(config.sqliteDriver)
            assertIs<MultipleConnection>(config.connectionPoolConfiguration)
        } finally {
            db.close()
        }
    }

    private fun roomConfiguration(db: RoomDatabase): DatabaseConfiguration {
        val field = RoomDatabase::class.java.getDeclaredField("configuration")
        field.isAccessible = true
        return field.get(db) as DatabaseConfiguration
    }
}
