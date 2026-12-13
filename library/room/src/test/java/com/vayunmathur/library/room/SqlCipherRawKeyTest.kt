package com.vayunmathur.library.room

import android.content.Context
import androidx.room3.DatabaseConfiguration
import androidx.room3.MultipleConnection
import androidx.room3.RoomDatabase
import androidx.room3.SingleConnection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.databases
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        // Golden vector verified with Python hashlib.pbkdf2_hmac('sha512', ...).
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

        // Verify the UTF-8 fallback loop produces byte-identical output to the JCA ASCII path.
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
    fun `formatSqlCipherRawKey produces 99-byte x literal with 64-hex key and 32-hex salt`() {
        val key = ByteArray(32) { (0xA0 + it).toByte() }
        val salt = ByteArray(16) { (0x10 + it).toByte() }
        val formatted = formatSqlCipherRawKey(key, salt)
        assertEquals(99, formatted.size)
        assertEquals("x'${key.toLowerHex()}${salt.toLowerHex()}'", String(formatted, Charsets.US_ASCII))

        assertFailsWith<IllegalArgumentException> { formatSqlCipherRawKey(ByteArray(31), salt) }
        assertFailsWith<IllegalArgumentException> { formatSqlCipherRawKey(key, ByteArray(15)) }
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
    fun `resolveAutoManagedDriverKey caches derived key and bypasses PBKDF2 on warm opens`() {
        val dbName = "raw-key-warm-db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        val salt = ByteArray(16) { (it + 1).toByte() }
        val saltHex = salt.toLowerHex()
        dbFile.writeBytes(salt + ByteArray(64) { 0x22 })
        try {
            val helper = DatabaseHelper(context)
            helper.storePassphrase("auto-passphrase")

            // Cold open: cache miss -> derives via PBKDF2 and stores wrapped raw key.
            val first =
                assertNotNull(
                    resolveAutoManagedDriverKey(context, dbName, "auto-passphrase", kdfIterations = 100),
                )
            val expectedRawKey = deriveSqlCipherV4Key("auto-passphrase", salt, iterations = 100)
            assertContentEquals(formatSqlCipherRawKey(expectedRawKey, salt), first)
            assertContentEquals(expectedRawKey, helper.getCachedRawKey(dbName, saltHex))

            // Seed a distinct sentinel key under the same (dbName, saltHex) to prove a warm open
            // returns the cached value directly without running PBKDF2.
            val sentinel = ByteArray(32) { (0x40 + it).toByte() }
            helper.storeCachedRawKey(dbName, saltHex, sentinel)
            val second =
                assertNotNull(
                    resolveAutoManagedDriverKey(context, dbName, "auto-passphrase", kdfIterations = 100),
                )
            assertContentEquals(formatSqlCipherRawKey(sentinel, salt), second)

            // Simulate a backup restore replacing the DB file with a new header salt:
            // cache misses on salt mismatch, derives for the new salt, and updates the cache.
            val newSalt = ByteArray(16) { (0xE0 + it).toByte() }
            dbFile.writeBytes(newSalt + ByteArray(64) { 0x33 })
            val afterRestore =
                assertNotNull(
                    resolveAutoManagedDriverKey(context, dbName, "auto-passphrase", kdfIterations = 100),
                )
            val expectedAfterRestore = deriveSqlCipherV4Key("auto-passphrase", newSalt, iterations = 100)
            assertContentEquals(formatSqlCipherRawKey(expectedAfterRestore, newSalt), afterRestore)
            assertContentEquals(expectedAfterRestore, helper.getCachedRawKey(dbName, newSalt.toLowerHex()))
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `resolveAutoManagedDriverKey derives and caches fresh salt for brand-new database`() {
        val dbName = "raw-key-new-db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.delete()
        try {
            val helper = DatabaseHelper(context)
            helper.storePassphrase("brand-new-pass")
            val fixedSalt = ByteArray(16) { (0x90 + it).toByte() }

            val keySpec =
                assertNotNull(
                    resolveAutoManagedDriverKey(
                        context = context,
                        dbName = dbName,
                        password = "brand-new-pass",
                        saltGenerator = { fixedSalt },
                        kdfIterations = 100,
                    ),
                )
            val expectedKey = deriveSqlCipherV4Key("brand-new-pass", fixedSalt, iterations = 100)
            assertContentEquals(formatSqlCipherRawKey(expectedKey, fixedSalt), keySpec)
            assertContentEquals(expectedKey, helper.getCachedRawKey(dbName, fixedSalt.toLowerHex()))

            // Once SQLCipher creates the file with fixedSalt in bytes 0..15, next open hits cache.
            dbFile.parentFile?.mkdirs()
            dbFile.writeBytes(fixedSalt + ByteArray(48))
            val warmSpec =
                assertNotNull(
                    resolveAutoManagedDriverKey(context, dbName, "brand-new-pass", kdfIterations = 100),
                )
            assertContentEquals(keySpec, warmSpec)
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `buildDatabase uses cached raw key and multi-connection pool for keystore opens`() {
        val dbName = "builder-raw-key-db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        val salt = ByteArray(16) { (0x20 + it).toByte() }
        val saltHex = salt.toLowerHex()
        dbFile.writeBytes(salt + ByteArray(64) { 0x77 })
        try {
            val helper = DatabaseHelper(context)
            helper.storePassphrase("keystore-auto-pass")
            val preCached = ByteArray(32) { (0x10 + it).toByte() }
            helper.storeCachedRawKey(dbName, saltHex, preCached)

            val db = context.buildDatabaseUncached(TestDatabase::class.java, dbName = dbName)
            try {
                val config = roomConfiguration(db)
                val driverPassphrase = driverPassphraseBytes(config)
                assertContentEquals(formatSqlCipherRawKey(preCached, salt), driverPassphrase)
                assertIs<MultipleConnection>(config.connectionPoolConfiguration)
            } finally {
                db.close()
            }
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `buildDatabase never caches explicit user passwords and keeps single connection pool`() {
        val dbName = "builder-explicit-pw-db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        val salt = ByteArray(16) { (0x30 + it).toByte() }
        dbFile.writeBytes(salt + ByteArray(64) { 0x11 })
        try {
            val db =
                context.buildDatabaseUncached(
                    TestDatabase::class.java,
                    encryptionPassword = "user-vault-password",
                    dbName = dbName,
                )
            try {
                val config = roomConfiguration(db)
                assertContentEquals(
                    "user-vault-password".toByteArray(Charsets.UTF_8),
                    driverPassphraseBytes(config),
                )
                assertIs<SingleConnection>(config.connectionPoolConfiguration)
                val prefs = context.getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
                assertTrue(
                    prefs.all.keys.none { it.startsWith("raw_key_") },
                    "explicit user passwords must never be persisted to raw-key cache",
                )
            } finally {
                db.close()
            }
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `buildDatabase falls back to passphrase and single connection pool on unusable header`() {
        val dbName = "builder-fallback-db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        // Truncated 8-byte file cannot carry a 16-byte SQLCipher salt header.
        dbFile.writeBytes(ByteArray(8) { 0x55 })
        try {
            val helper = DatabaseHelper(context)
            helper.storePassphrase("fallback-passphrase")

            val db = context.buildDatabaseUncached(TestDatabase::class.java, dbName = dbName)
            try {
                val config = roomConfiguration(db)
                assertContentEquals(
                    "fallback-passphrase".toByteArray(Charsets.UTF_8),
                    driverPassphraseBytes(config),
                )
                assertIs<SingleConnection>(config.connectionPoolConfiguration)
                assertNull(helper.getCachedRawKey(dbName, "00000000000000000000000000000000"))
            } finally {
                db.close()
            }
        } finally {
            dbFile.delete()
        }
    }

    private fun roomConfiguration(db: RoomDatabase): DatabaseConfiguration {
        val field = RoomDatabase::class.java.getDeclaredField("configuration")
        field.isAccessible = true
        return field.get(db) as DatabaseConfiguration
    }

    private fun driverPassphraseBytes(config: DatabaseConfiguration): ByteArray {
        val driver = assertIs<SQLCipherDriver>(config.sqliteDriver)
        val field = SQLCipherDriver::class.java.getDeclaredField("passphrase")
        field.isAccessible = true
        return field.get(driver) as ByteArray
    }
}
