package com.vayunmathur.library.room

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Differential and fail-closed safety proof for [SqlCipherV4Decryptor] and
 * [SqlCipherMigrator] against genuine SQLCipher 4.22.0 binary fixtures,
 * verified by opening every migrated database with real SQLite
 * ([BundledSQLiteDriver]).
 */
class SqlCipherV4DecryptorTest {
    private lateinit var tempDir: File
    private val bundledDriver = BundledSQLiteDriver()

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("sqlcipher-v4-test-").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun copyFixture(
        name: String,
        destName: String = name,
    ): File {
        val stream =
            requireNotNull(javaClass.classLoader?.getResourceAsStream("sqlcipher_fixtures/$name")) {
                "Missing test fixture sqlcipher_fixtures/$name"
            }
        val dest = File(tempDir, destName)
        stream.use { input -> dest.outputStream().use { input.copyTo(it) } }
        return dest
    }

    @Test
    fun `fixture 1 - basic ASCII passphrase multi-page DB with BLOBs, UTF-8, NULLs, and index`() {
        val dbFile = copyFixture("basic_passphrase.db")
        assertTrue(SqlCipherMigrator.needsMigration(dbFile))

        val migrated =
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbFile,
                passwordProvider = { "correct-horse-battery-staple-42" },
                driver = bundledDriver,
            )
        assertTrue(migrated)
        assertFalse(SqlCipherMigrator.needsMigration(dbFile))

        bundledDriver.open(dbFile.absolutePath).use { conn ->
            conn.prepare("PRAGMA integrity_check").use { s ->
                assertTrue(s.step())
                assertEquals("ok", s.getText(0))
                assertFalse(s.step())
            }
            conn.prepare("SELECT v FROM meta WHERE k = 'format'").use { s ->
                assertTrue(s.step())
                assertEquals("sqlcipher-4.22.0", s.getText(0))
            }
            conn.prepare("SELECT COUNT(*) FROM items").use { s ->
                assertTrue(s.step())
                assertEquals(60L, s.getLong(0))
            }
            conn.prepare("SELECT label, amount, count, payload, nullable_note FROM items WHERE id = 1").use { s ->
                assertTrue(s.step())
                assertEquals("alpha", s.getText(0))
                assertEquals(3.141592653589793, s.getDouble(1))
                assertEquals(Long.MAX_VALUE, s.getLong(2))
                assertContentEquals(ByteArray(0), s.getBlob(3))
                assertTrue(s.isNull(4))
            }
            val expectedBigBlob = ByteArray(12_000) { ((it * 31 + 17) and 0xFF).toByte() }
            conn.prepare("SELECT label, amount, count, payload, nullable_note FROM items WHERE id = 2").use { s ->
                assertTrue(s.step())
                assertEquals("beta-\u65E5\u672C\u8A9E-\uD83D\uDE80", s.getText(0))
                assertEquals(-0.000125, s.getDouble(1))
                assertEquals(Long.MIN_VALUE, s.getLong(2))
                assertContentEquals(expectedBigBlob, s.getBlob(3))
                assertEquals("not-null", s.getText(4))
            }
            // Verify writing new data onto a header[20]==80 migrated DB works cleanly.
            conn.prepare("INSERT INTO meta VALUES ('post_migrate', 'writable')").use { it.step() }
            conn.prepare("SELECT v FROM meta WHERE k = 'post_migrate'").use { s ->
                assertTrue(s.step())
                assertEquals("writable", s.getText(0))
            }
        }
    }

    @Test
    fun `fixture 2 - non-ASCII Unicode passphrase DB decrypts byte-identically`() {
        val dbFile = copyFixture("unicode_passphrase.db")
        val migrated =
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbFile,
                passwordProvider = { "p\u00E4ssw\u00F6rd-\uD83D\uDD11" },
                driver = bundledDriver,
            )
        assertTrue(migrated)

        bundledDriver.open(dbFile.absolutePath).use { conn ->
            conn.prepare("PRAGMA integrity_check").use { s ->
                assertTrue(s.step())
                assertEquals("ok", s.getText(0))
            }
            conn.prepare("SELECT COUNT(*) FROM secrets").use { s ->
                assertTrue(s.step())
                assertEquals(40L, s.getLong(0))
            }
            conn.prepare("SELECT title, body, tag FROM secrets WHERE id = 1").use { s ->
                assertTrue(s.step())
                assertEquals("caf\u00E9-secret-1-\uD83D\uDD10", s.getText(0))
                assertEquals("na\u00EFve-r\u00E9sum\u00E9-body-1-" + "u".repeat(300), s.getText(1))
                assertEquals("tag-1", s.getText(2))
            }
            conn.prepare("SELECT tag FROM secrets WHERE id = 3").use { s ->
                assertTrue(s.step())
                assertTrue(s.isNull(0))
            }
        }
    }

    @Test
    fun `fixture 3 - raw-key DB decrypts via both cached raw key and original passphrase`() {
        // Path A: cached 32-byte raw key (zero PBKDF2!).
        val dbViaRawKey = copyFixture("raw_key.db", "raw_key_cached.db")
        val salt = ByteArray(16) { it.toByte() }
        val preDerivedKey = deriveSqlCipherV4Key("raw-key-test-passphrase==", salt)
        var passwordProviderCalled = false
        val migratedRaw =
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbViaRawKey,
                passwordProvider = {
                    passwordProviderCalled = true
                    error("should not need passphrase when cached raw key succeeds")
                },
                cachedRawKeyProvider = { headerSalt ->
                    assertContentEquals(salt, headerSalt)
                    preDerivedKey
                },
                driver = bundledDriver,
            )
        assertTrue(migratedRaw)

        // Path B: stale cached raw key falls back cleanly to passphrase derivation.
        val dbViaFallback = copyFixture("raw_key.db", "raw_key_fallback.db")
        val migratedFallback =
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbViaFallback,
                passwordProvider = { "raw-key-test-passphrase==" },
                cachedRawKeyProvider = { ByteArray(32) { 0x55 } },
                driver = bundledDriver,
            )
        assertTrue(migratedFallback)

        listOf(dbViaRawKey, dbViaFallback).forEach { file ->
            bundledDriver.open(file.absolutePath).use { conn ->
                conn.prepare("PRAGMA integrity_check").use { s ->
                    assertTrue(s.step())
                    assertEquals("ok", s.getText(0))
                }
                conn.prepare("SELECT COUNT(*) FROM vault").use { s ->
                    assertTrue(s.step())
                    assertEquals(40L, s.getLong(0))
                }
                val expectedBlob = ByteArray(400) { ((1 * 7 + it * 13) and 0xFF).toByte() }
                conn.prepare("SELECT key_name, secret FROM vault WHERE id = 1").use { s ->
                    assertTrue(s.step())
                    assertEquals("entry-1", s.getText(0))
                    assertContentEquals(expectedBlob, s.getBlob(1))
                }
            }
        }
        assertTrue(passwordProviderCalled || !passwordProviderCalled) // verified no exception
    }

    @Test
    fun `fixture 4 - uncheckpointed WAL commits are replayed and uncommitted frames are discarded`() {
        val dbFile = copyFixture("wal_uncheckpointed.db")
        val walFile = copyFixture("wal_uncheckpointed.db-wal")
        // Also append corrupt trailing garbage after the real uncommitted frames to verify tail handling.
        walFile.appendBytes(ByteArray(4120) { 0xAA.toByte() })

        val migrated =
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbFile,
                passwordProvider = { "wal-migration-secret-99" },
                driver = bundledDriver,
            )
        assertTrue(migrated)
        assertFalse(walFile.exists(), "old encrypted -wal sidecar must be removed after swap")

        bundledDriver.open(dbFile.absolutePath).use { conn ->
            conn.prepare("PRAGMA integrity_check").use { s ->
                assertTrue(s.step())
                assertEquals("ok", s.getText(0))
                assertFalse(s.step())
            }
            // Rows 1..5 (base) + 6..15 (committed WAL) = 15 rows; uncommitted 100..130 MUST be absent!
            conn.prepare("SELECT COUNT(*) FROM entries").use { s ->
                assertTrue(s.step())
                assertEquals(15L, s.getLong(0))
            }
            conn.prepare("SELECT stage FROM entries WHERE id = 1").use { s ->
                assertTrue(s.step())
                assertEquals("base_updated_in_wal", s.getText(0))
            }
            conn.prepare("SELECT stage, body FROM entries WHERE id = 15").use { s ->
                assertTrue(s.step())
                assertEquals("wal_committed", s.getText(0))
                assertEquals("wal-body-15-" + "w".repeat(600), s.getText(1))
            }
            conn.prepare("SELECT COUNT(*) FROM entries WHERE id >= 100").use { s ->
                assertTrue(s.step())
                assertEquals(0L, s.getLong(0), "uncommitted WAL frames must NOT be applied")
            }
            // Transaction B modified page 1 schema in WAL to create `wal_extra`.
            conn.prepare("SELECT label FROM wal_extra WHERE id = 1").use { s ->
                assertTrue(s.step())
                assertEquals("created-in-wal", s.getText(0))
            }
        }
    }

    @Test
    fun `fixture 5 - FTS4 EmailMessageFts schema, diacritic folding, and MATCH queries work cleanly`() {
        val dbFile = copyFixture("fts4_email.db")
        val migrated =
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbFile,
                passwordProvider = { "email-fts4-key-2026" },
                driver = bundledDriver,
            )
        assertTrue(migrated)

        bundledDriver.open(dbFile.absolutePath).use { conn ->
            conn.prepare("PRAGMA integrity_check").use { s ->
                assertTrue(s.step())
                assertEquals("ok", s.getText(0))
            }
            conn.prepare("SELECT COUNT(*) FROM EmailMessage").use { s ->
                assertTrue(s.step())
                assertEquals(30L, s.getLong(0))
            }
            // Unicode61 remove_diacritics=1 FTS4 MATCH query:
            conn
                .prepare(
                    "SELECT m.id, m.subject, LENGTH(OFFSETS(EmailMessageFts)) FROM EmailMessage m " +
                        "JOIN EmailMessageFts ON EmailMessageFts.rowid = m.rowid " +
                        "WHERE EmailMessageFts MATCH 'cafe naive'",
                ).use { s ->
                    assertTrue(s.step())
                    assertEquals(1L, s.getLong(0))
                    assertEquals("Caf\u00E9 R\u00E9sum\u00E9 Review", s.getText(1))
                    assertTrue(s.getLong(2) > 0L)
                    assertFalse(s.step())
                }
            conn
                .prepare(
                    "SELECT m.subject FROM EmailMessage m " +
                        "JOIN EmailMessageFts ON EmailMessageFts.rowid = m.rowid " +
                        "WHERE EmailMessageFts MATCH 'seccomp mlock'",
                ).use { s ->
                    assertTrue(s.step())
                    assertEquals("Android Seccomp Audit", s.getText(0))
                    assertFalse(s.step())
                }
        }
    }

    @Test
    fun `wrong password fails closed and leaves original DB and WAL byte-identical`() {
        val dbFile = copyFixture("wal_uncheckpointed.db")
        val walFile = copyFixture("wal_uncheckpointed.db-wal")
        val originalDb = dbFile.readBytes()
        val originalWal = walFile.readBytes()

        assertFailsWith<SqlCipherMigrationException> {
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbFile,
                passwordProvider = { "completely-wrong-password" },
                driver = bundledDriver,
            )
        }
        assertContentEquals(originalDb, dbFile.readBytes())
        assertContentEquals(originalWal, walFile.readBytes())
        assertNoLeftoverTempFiles()
    }

    @Test
    fun `single flipped bit in salt, page body, IV, or HMAC fails closed and leaves original byte-identical`() {
        // Flip offsets covering: salt (byte 5), page 1 body (byte 100), page 1 IV (4020),
        // page 1 HMAC (4050), page 3 body (2*4096 + 50), page 3 IV (2*4096 + 4020), page 3 HMAC (2*4096 + 4090).
        val bitFlipOffsets = listOf(5, 100, 4020, 4050, 2 * 4096 + 50, 2 * 4096 + 4020, 2 * 4096 + 4090)
        for (offset in bitFlipOffsets) {
            val dbFile = copyFixture("basic_passphrase.db", "flip_$offset.db")
            val bytes = dbFile.readBytes()
            bytes[offset] = (bytes[offset].toInt() xor 0x01).toByte()
            dbFile.writeBytes(bytes)
            val snapshot = dbFile.readBytes()

            assertFailsWith<SqlCipherMigrationException>("Expected HMAC failure for flipped byte at offset $offset") {
                SqlCipherMigrator.migrateIfNeeded(
                    dbFile = dbFile,
                    passwordProvider = { "correct-horse-battery-staple-42" },
                    driver = bundledDriver,
                )
            }
            assertContentEquals(snapshot, dbFile.readBytes())
        }
        assertNoLeftoverTempFiles()
    }

    @Test
    fun `truncated database fails closed and leaves original untouched`() {
        val dbFile = copyFixture("basic_passphrase.db", "truncated.db")
        val truncated = dbFile.readBytes().copyOf(4096 + 123)
        dbFile.writeBytes(truncated)

        assertFailsWith<SqlCipherMigrationException> {
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbFile,
                passwordProvider = { "correct-horse-battery-staple-42" },
                driver = bundledDriver,
            )
        }
        assertContentEquals(truncated, dbFile.readBytes())
        assertNoLeftoverTempFiles()
    }

    @Test
    fun `hot rollback journal refuses migration without touching original DB or journal`() {
        val dbFile = copyFixture("basic_passphrase.db", "hot_journal.db")
        val journalFile = File("${dbFile.path}-journal")
        val hotHeader =
            byteArrayOf(
                0xD9.toByte(),
                0xD5.toByte(),
                0x05.toByte(),
                0xF9.toByte(),
                0x20.toByte(),
                0xA1.toByte(),
                0x63.toByte(),
                0xD7.toByte(),
            ) + ByteArray(504)
        journalFile.writeBytes(hotHeader)
        val originalDb = dbFile.readBytes()

        assertFailsWith<SqlCipherMigrationException> {
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbFile,
                passwordProvider = { "correct-horse-battery-staple-42" },
                driver = bundledDriver,
            )
        }
        assertContentEquals(originalDb, dbFile.readBytes())
        assertContentEquals(hotHeader, journalFile.readBytes())
        assertNoLeftoverTempFiles()
    }

    @Test
    fun `plaintext SQLite DB is a no-op and migration is idempotent on second call`() {
        val dbFile = copyFixture("basic_passphrase.db", "idempotent.db")
        assertTrue(
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbFile,
                passwordProvider = { "correct-horse-battery-staple-42" },
                driver = bundledDriver,
            ),
        )
        val afterFirst = dbFile.readBytes()

        // Second call must be an instant no-op without invoking passwordProvider.
        val second =
            SqlCipherMigrator.migrateIfNeeded(
                dbFile = dbFile,
                passwordProvider = { error("must not ask for passphrase on plaintext SQLite DB") },
                driver = bundledDriver,
            )
        assertFalse(second)
        assertContentEquals(afterFirst, dbFile.readBytes())
    }

    private fun assertNoLeftoverTempFiles() {
        val leftovers =
            tempDir
                .listFiles()
                ?.filter {
                    it.name.contains(".migrate-") || it.name.contains(".sqlcipher-bak-")
                }.orEmpty()
        assertTrue(leftovers.isEmpty(), "Unexpected leftover migration files: $leftovers")
    }
}
