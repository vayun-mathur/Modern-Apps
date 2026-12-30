package com.vayunmathur.library.room

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.DbBackupCodec
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * Room [DbBackupCodec] backed by Android's framework SQLite (`sqlite-framework`)
 * and the pure-Kotlin SQLCipher v4 decryptor.
 *
 * Exports a Room database to a consistent plaintext SQLite file (checkpointing
 * any WAL sidecar first, or decrypting transparently if the source database has
 * not yet been migrated from SQLCipher v4). Imports both plaintext SQLite
 * backups and legacy SQLCipher v4 backups using a fail-closed temp-verify-swap
 * protocol (`PRAGMA integrity_check` == `"ok"` before touching the live DB).
 */
object SqlCipherDbCodec : DbBackupCodec {
    private const val TAG = "RoomDbCodec"
    private const val COPY_BUFFER_BYTES = 64 * 1024

    override fun exportDatabase(
        context: Context,
        dbName: String,
        password: String,
        outputFile: File,
    ) {
        val dbFile = context.getDatabasePath(dbName)
        if (!dbFile.exists()) {
            Log.status(TAG, "exportDatabase: Database file does not exist!")
            return
        }

        val parent = outputFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        if (outputFile.exists()) {
            outputFile.delete()
        }

        if (SqlCipherMigrator.needsMigration(dbFile)) {
            exportLegacySqlCipher(context, dbName, dbFile, password, outputFile)
            return
        }

        checkpointWalIfPresent(dbFile)
        copyWithSync(dbFile, outputFile)
    }

    /**
     * Imports [inputFile] (either plaintext SQLite or a legacy SQLCipher v4
     * encrypted backup) without ever putting the live database at risk until the
     * replacement is proven good:
     *
     * 1. Stage the plaintext replacement into a sibling temp file (copying a
     *    plaintext input or decrypting a SQLCipher v4 input with [password]).
     * 2. Verify it with `PRAGMA integrity_check` == `"ok"` and readable
     *    `sqlite_master`.
     * 3. Atomically swap: rename live files to `*.bak-*`, rename the temp in,
     *    delete the backups only after the swap succeeds.
     */
    override fun importDatabase(
        context: Context,
        dbName: String,
        password: String,
        inputFile: File,
    ) {
        val dbFile = context.getDatabasePath(dbName)
        if (!inputFile.exists() || inputFile.length() == 0L) {
            throw IOException("importDatabase: input file missing or empty: ${inputFile.path}")
        }
        val parent =
            dbFile.parentFile
                ?: throw IOException("importDatabase: database has no parent directory: ${dbFile.path}")
        parent.mkdirs()

        val tempFile = File(parent, "${dbFile.name}.import-${UUID.randomUUID()}.tmp")
        try {
            if (SqlCipherV4Decryptor.isPlaintextSqlite(inputFile)) {
                copyWithSync(inputFile, tempFile)
            } else {
                SqlCipherV4Decryptor.decryptDatabaseToFile(
                    dbFile = inputFile,
                    outputFile = tempFile,
                    password = password,
                    walFile = null,
                )
            }
            SqlCipherMigrator.verifySqliteIntegrity(tempFile)
            SqlCipherMigrator.deleteSidecars(tempFile)
            SqlCipherMigrator.swapDatabaseIntoPlace(tempFile, dbFile, ".bak-")
        } finally {
            SqlCipherMigrator.deleteWithSidecars(tempFile)
        }
    }

    private fun exportLegacySqlCipher(
        context: Context,
        dbName: String,
        dbFile: File,
        password: String,
        outputFile: File,
    ) {
        val salt = SqlCipherV4Decryptor.readSaltForMigration(dbFile)
        val cachedRawKey =
            runCatching {
                DatabaseHelper(context).getCachedRawKey(dbName, salt.toLowerHex())
            }.getOrNull()
        SqlCipherV4Decryptor.decryptDatabaseToFile(
            dbFile = dbFile,
            outputFile = outputFile,
            password = password,
            cachedRawKey = cachedRawKey,
        )
        SqlCipherMigrator.verifySqliteIntegrity(outputFile)
        SqlCipherMigrator.deleteSidecars(outputFile)
    }

    private fun checkpointWalIfPresent(dbFile: File) {
        val wal = File("${dbFile.path}-wal")
        if (!wal.exists() || wal.length() == 0L) return
        val db =
            SQLiteDatabase.openDatabase(
                dbFile.canonicalPath,
                null,
                SQLiteDatabase.OPEN_READWRITE,
            )
        try {
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        } finally {
            db.close()
        }
    }

    private fun copyWithSync(
        source: File,
        dest: File,
    ) {
        FileInputStream(source).use { input ->
            FileOutputStream(dest).use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n > 0) output.write(buffer, 0, n)
                }
                output.flush()
                output.fd.sync()
            }
        }
    }
}

/** Alias naming the codec by its Room / framework-SQLite role. */
typealias RoomDbCodec = SqlCipherDbCodec
