package com.vayunmathur.youpipe.platform

import android.content.Context
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.room.loadSqlCipher
import com.vayunmathur.library.util.DbBackupCodec
import com.vayunmathur.youpipe.data.YOUPIPE_EXCLUDED_TABLES
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/**
 * [DbBackupCodec] for YouPipe: the [SqlCipherDbCodec] plaintext round-trip
 * (export the SQLCipher database to plaintext on the old device, re-encrypt
 * under the new device's key on restore), with the cache tables in
 * [YOUPIPE_EXCLUDED_TABLES] stripped from the plaintext payload in both
 * directions. User data (subscriptions, history, playlists, tuned
 * preferences) crosses devices; regenerable caches never leave the device
 * and never land on the new one — including from a payload written by a
 * version that did not strip them.
 *
 * Stripping happens only on the plaintext temp files the codec owns. A
 * payload that cannot be opened aborts the import before the delegate's
 * verified swap, so the live database stays untouched.
 */
object YouPipeDbBackupCodec : DbBackupCodec {
    override fun exportDatabase(context: Context, dbName: String, password: String, outputFile: File) {
        val parent = outputFile.parentFile
        if (parent == null) {
            SqlCipherDbCodec.exportDatabase(context, dbName, password, outputFile)
            return
        }
        parent.mkdirs()
        val raw = File(parent, "${outputFile.name}.raw")
        try {
            SqlCipherDbCodec.exportDatabase(context, dbName, password, raw)
            if (!raw.exists() || raw.length() == 0L) {
                // No source database (or an empty export): produce no output,
                // matching the delegate, so the backup carries no DB entity.
                outputFile.delete()
                return
            }
            stripExcludedTables(raw)
            if (outputFile.exists()) outputFile.delete()
            if (!raw.renameTo(outputFile)) {
                raw.copyTo(outputFile, overwrite = true)
                raw.delete()
            }
        } finally {
            deleteWithSidecars(raw)
        }
    }

    override fun importDatabase(context: Context, dbName: String, password: String, inputFile: File) {
        // No-op for a missing/empty input: the delegate then fails before
        // touching the live database, exactly as without this codec.
        stripExcludedTables(inputFile)
        SqlCipherDbCodec.importDatabase(context, dbName, password, inputFile)
    }

    /**
     * Deletes every [YOUPIPE_EXCLUDED_TABLES] row present in the plaintext
     * SQLite file [plainDb] and vacuums, so freed cache content does not
     * survive in unused pages. Missing/empty files are left alone.
     */
    internal fun stripExcludedTables(plainDb: File) {
        if (!plainDb.exists() || plainDb.length() == 0L) return
        loadSqlCipher()
        val db = SQLiteDatabase.openDatabase(
            plainDb.canonicalPath,
            "",
            null,
            SQLiteDatabase.OPEN_READWRITE,
            null,
        )
        try {
            val present = mutableSetOf<String>()
            db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null)?.use { cursor ->
                while (cursor.moveToNext()) present += cursor.getString(0)
            }
            val stripped = YOUPIPE_EXCLUDED_TABLES.intersect(present)
            stripped.forEach { table -> db.rawExecSQL("DELETE FROM \"$table\"") }
            if (stripped.isNotEmpty()) db.rawExecSQL("VACUUM")
        } finally {
            db.close()
        }
    }

    private fun deleteWithSidecars(file: File) {
        file.delete()
        File("${file.path}-wal").delete()
        File("${file.path}-shm").delete()
        File("${file.path}-journal").delete()
    }
}
