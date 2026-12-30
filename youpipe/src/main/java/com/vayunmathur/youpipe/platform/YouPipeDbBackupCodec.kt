package com.vayunmathur.youpipe.platform

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.DbBackupCodec
import com.vayunmathur.youpipe.data.YOUPIPE_EXCLUDED_TABLES
import java.io.File

/**
 * [DbBackupCodec] for YouPipe: delegates backup export/import to
 * [SqlCipherDbCodec] while stripping the regenerable cache tables in
 * [YOUPIPE_EXCLUDED_TABLES] from the plaintext payload in both directions.
 * User data (subscriptions, history, playlists, tuned preferences) crosses
 * devices; regenerable caches never leave the device and never land on the
 * new one.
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
        val db = SQLiteDatabase.openDatabase(
            plainDb.canonicalPath,
            null,
            SQLiteDatabase.OPEN_READWRITE,
        )
        try {
            val present = mutableSetOf<String>()
            db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { cursor ->
                while (cursor.moveToNext()) present += cursor.getString(0)
            }
            val stripped = YOUPIPE_EXCLUDED_TABLES.intersect(present)
            stripped.forEach { table -> db.execSQL("DELETE FROM \"$table\"") }
            if (stripped.isNotEmpty()) db.execSQL("VACUUM")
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
