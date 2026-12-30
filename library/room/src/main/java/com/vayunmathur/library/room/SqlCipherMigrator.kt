package com.vayunmathur.library.room

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.AndroidSQLiteDriver
import java.io.File
import java.io.IOException
import java.util.UUID
import android.database.sqlite.SQLiteException as AndroidSQLiteException
import androidx.sqlite.SQLiteException as AndroidxSQLiteException

/**
 * Atomic, fail-closed SQLCipher v4 -> plaintext SQLite migrator.
 *
 * Protocol:
 * 1. Inspect header: missing, 0-byte (with no WAL), or `"SQLite format 3\0"` -> no-op.
 * 2. Refuse safely if a hot rollback journal (`-journal`) is present.
 * 3. Decrypt all pages + committed `-wal` frames into sibling `<db>.migrate-<uuid>.tmp` + fsync.
 * 4. Verify `.tmp` via [SQLiteDriver] (`PRAGMA integrity_check` == `"ok"` and `sqlite_master` readable).
 * 5. Atomically rename live `<db>` (+ `-wal`, `-shm`, `-journal`) to `*.sqlcipher-bak-<uuid>`,
 *    rename `.tmp` into `<db>`, and delete `.sqlcipher-bak-*` ONLY AFTER the swap succeeds.
 *    Any failure rolls back `.sqlcipher-bak-*` and deletes only `.tmp`, leaving the live DB untouched.
 */
internal object SqlCipherMigrator {
    private const val MIGRATE_TMP_MARKER = ".migrate-"
    private const val BACKUP_SUFFIX_MARKER = ".sqlcipher-bak-"
    private const val MIN_WAL_HEADER_BYTES = SqlCipherV4Decryptor.WAL_HEADER_LEN.toLong()
    private val SIDECAR_EXTENSIONS = listOf("-wal", "-shm", "-journal")

    private inline fun requireValid(
        condition: Boolean,
        message: () -> String,
    ) {
        if (!condition) throw SqlCipherMigrationException(message())
    }

    private inline fun requireIo(
        condition: Boolean,
        message: () -> String,
    ) {
        if (!condition) throw IOException(message())
    }

    fun needsMigration(dbFile: File): Boolean {
        if (dbFile.isDirectory) return false
        if (!dbFile.exists()) return false
        if (dbFile.length() == 0L) {
            val wal = File("${dbFile.path}-wal")
            return wal.exists() && wal.length() >= MIN_WAL_HEADER_BYTES
        }
        return !SqlCipherV4Decryptor.isPlaintextSqlite(dbFile)
    }

    /**
     * Migrates [dbFile] in place if it is SQLCipher v4 encrypted. Returns `true`
     * if migration ran and succeeded, `false` if [dbFile] did not require migration.
     */
    fun migrateIfNeeded(
        dbFile: File,
        passwordProvider: () -> String,
        cachedRawKeyProvider: ((ByteArray) -> ByteArray?)? = null,
        onMigrated: (() -> Unit)? = null,
        driver: SQLiteDriver = AndroidSQLiteDriver(),
    ): Boolean {
        if (!needsMigration(dbFile)) return false

        val parent =
            dbFile.parentFile
                ?: throw SqlCipherMigrationException("Database has no parent directory: ${dbFile.path}")
        parent.mkdirs()

        val salt = SqlCipherV4Decryptor.readSaltForMigration(dbFile)
        val cachedRawKey = cachedRawKeyProvider?.invoke(salt)
        val password = if (cachedRawKey != null) runCatching { passwordProvider() }.getOrNull() else passwordProvider()

        val tempFile = File(parent, "${dbFile.name}$MIGRATE_TMP_MARKER${UUID.randomUUID()}.tmp")
        try {
            SqlCipherV4Decryptor.decryptDatabaseToFile(
                dbFile = dbFile,
                outputFile = tempFile,
                password = password,
                cachedRawKey = cachedRawKey,
            )
            verifySqliteIntegrity(tempFile, driver)
            deleteSidecars(tempFile)
            swapDatabaseIntoPlace(tempFile, dbFile, BACKUP_SUFFIX_MARKER)
        } finally {
            deleteWithSidecars(tempFile)
        }

        onMigrated?.invoke()
        return true
    }

    fun verifySqliteIntegrity(
        file: File,
        driver: SQLiteDriver = AndroidSQLiteDriver(),
    ) {
        requireValid(file.exists() && file.length() > 0L) {
            "Candidate SQLite file is missing or empty: ${file.name}"
        }
        requireValid(SqlCipherV4Decryptor.isPlaintextSqlite(file)) {
            "Candidate file is not a plaintext SQLite database: ${file.name}"
        }
        val connection = openForVerification(file, driver)
        try {
            runVerificationPragmas(connection)
        } finally {
            runCatching { connection.close() }
        }
    }

    private fun openForVerification(
        file: File,
        driver: SQLiteDriver,
    ): SQLiteConnection =
        try {
            driver.open(file.absolutePath)
        } catch (e: AndroidSQLiteException) {
            throw SqlCipherMigrationException("Failed to open candidate SQLite database: ${file.name}", e)
        } catch (e: AndroidxSQLiteException) {
            throw SqlCipherMigrationException("Failed to open candidate SQLite database: ${file.name}", e)
        } catch (e: IllegalStateException) {
            throw SqlCipherMigrationException("Failed to open candidate SQLite database: ${file.name}", e)
        }

    private fun runVerificationPragmas(connection: SQLiteConnection) {
        try {
            val results = mutableListOf<String>()
            connection.prepare("PRAGMA integrity_check").use { stmt ->
                while (stmt.step()) {
                    results += stmt.getText(0)
                }
            }
            requireValid(results.size == 1 && results[0].equals("ok", ignoreCase = true)) {
                "PRAGMA integrity_check failed: ${results.joinToString("; ")}"
            }
            connection.prepare("SELECT count(*) FROM sqlite_master").use { stmt ->
                requireValid(stmt.step()) { "sqlite_master query returned no rows" }
            }
        } catch (e: AndroidSQLiteException) {
            throw SqlCipherMigrationException("SQLite verification query failed", e)
        } catch (e: AndroidxSQLiteException) {
            throw SqlCipherMigrationException("SQLite verification query failed", e)
        }
    }

    /**
     * Atomically swaps [tempFile] into [dbFile], backing up live `<db>` and all
     * sidecars (`-wal`, `-shm`, `-journal`) first and rolling them back on error.
     */
    internal fun swapDatabaseIntoPlace(
        tempFile: File,
        dbFile: File,
        backupMarker: String = BACKUP_SUFFIX_MARKER,
    ) {
        val suffix = "$backupMarker${UUID.randomUUID()}"
        val liveFiles = listOf(dbFile) + SIDECAR_EXTENSIONS.map { File("${dbFile.path}$it") }
        val backedUp = mutableListOf<Pair<File, File>>()
        try {
            liveFiles.forEach { live ->
                if (!live.exists()) return@forEach
                val bak = File("${live.path}$suffix")
                requireIo(live.renameTo(bak)) { "Failed to move ${live.path} aside during database swap" }
                backedUp += live to bak
            }
            requireIo(tempFile.renameTo(dbFile)) { "Failed to rename ${tempFile.path} into ${dbFile.path}" }
            SIDECAR_EXTENSIONS.forEach { ext ->
                val tmpSide = File("${tempFile.path}$ext")
                if (tmpSide.exists()) tmpSide.renameTo(File("${dbFile.path}$ext"))
            }
        } catch (e: IOException) {
            if (dbFile.exists() && backedUp.any { it.first == dbFile }) dbFile.delete()
            backedUp.asReversed().forEach { (live, bak) ->
                if (bak.exists()) bak.renameTo(live)
            }
            throw e
        }
        backedUp.forEach { (_, bak) -> bak.delete() }
    }

    internal fun deleteSidecars(file: File) {
        SIDECAR_EXTENSIONS.forEach { ext -> File("${file.path}$ext").delete() }
    }

    internal fun deleteWithSidecars(file: File) {
        file.delete()
        deleteSidecars(file)
    }
}
