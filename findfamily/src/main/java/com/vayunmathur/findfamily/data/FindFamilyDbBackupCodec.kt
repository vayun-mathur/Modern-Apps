package com.vayunmathur.findfamily.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import com.vayunmathur.findfamily.domain.FindFamilyPlatformBackup
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.DbBackupCodec
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Platform-backup codec for the Find Family database: the weather
 * [SqlCipherDbCodec] pattern (export to plaintext inside the backup payload,
 * re-encrypt under the new device's passphrase on import) plus the Find
 * Family sanitization from [FindFamilyPlatformBackup.sanitizeStatements].
 *
 * Export delegates to [SqlCipherDbCodec] first, then opens the resulting
 * plaintext SQLite file with the framework SQLite API (an exported plaintext
 * file is an ordinary SQLite database) and runs the sanitize statements, so
 * the payload that leaves the device contains no pairing secrets, no link
 * secrets and no tracker rows — see [FindFamilyPlatformBackup] for the full
 * key-material decision. Import is the plain codec import: the payload was
 * already sanitized at export time, and the codec builds and verifies the
 * re-encrypted replacement before swapping it in, so a corrupt payload
 * leaves the live database untouched.
 *
 * This codec is used only by the OS platform agent
 * ([com.vayunmathur.findfamily.platform.AppBackupAgent]). The manual,
 * user-chosen backup in `ui/BackupMenuButton` keeps using the raw
 * [SqlCipherDbCodec] with its existing DataStore-including contract.
 */
object FindFamilyDbBackupCodec : DbBackupCodec {

    override fun exportDatabase(context: Context, dbName: String, password: String, outputFile: File) {
        SqlCipherDbCodec.exportDatabase(context, dbName, password, outputFile)
        if (!outputFile.exists() || outputFile.length() == 0L) return
        scrubPlaintextExport(outputFile, ownUserId(context))
    }

    override fun importDatabase(context: Context, dbName: String, password: String, inputFile: File) {
        SqlCipherDbCodec.importDatabase(context, dbName, password, inputFile)
    }

    /**
     * This device's `userid` from the default DataStore, or null when it
     * cannot be read (locked storage, backup before first unlock, any store
     * failure). Reads the in-memory mirror first; only awaits disk hydration
     * off the main thread (backup runs on a background thread) so the main
     * thread is never blocked. A null result only means the own row is
     * sanitized like every other row instead of being dropped.
     */
    private fun ownUserId(context: Context): Long? = runCatching {
        val ds = DataStoreUtils.getInstance(context)
        ds.getLong("userid")
            ?: if (Looper.myLooper() == Looper.getMainLooper()) {
                null
            } else {
                runBlocking(Dispatchers.IO) { ds.getLongAwait("userid") }
            }
    }.getOrNull()

    /** Runs the sanitize statements against the plaintext export in place. */
    private fun scrubPlaintextExport(outputFile: File, ownUserId: Long?) {
        val db = SQLiteDatabase.openDatabase(
            outputFile.path,
            null,
            SQLiteDatabase.OPEN_READWRITE,
        )
        try {
            FindFamilyPlatformBackup.sanitizeStatements(ownUserId).forEach { statement ->
                db.execSQL(statement)
            }
        } finally {
            db.close()
        }
    }
}
