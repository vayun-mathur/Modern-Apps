package com.vayunmathur.appstore.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.DbBackupCodec
import java.io.File

/**
 * Backup codec for [DB_NAME] that keeps the catalog out of the backup.
 *
 * The one Room file mixes two kinds of rows:
 *  - user/trust state that must survive a move: [RepoEntity] (the repos the
 *    user configured, with their index-signing fingerprints),
 *    [PinnedStampEntity] (trust-on-first-use source-stamp pins) and
 *    [AccrescentTrustEntity] (the ed25519-verified Accrescent allowlist
 *    cache; restoring it together with the `accrescent_repodata` DataStore
 *    timestamp keeps the anti-rollback floor and the allowlist it guards
 *    consistent). Verification semantics are untouched: restored pins and
 *    allowlist entries are consulted by exactly the same checks as before.
 *  - [CachedAppEntity]: the multi-megabyte catalogue index of every app in
 *    every enabled repo. It is re-derived from the (signed) repo indexes on
 *    the next sync, so carrying it would bloat the backup payload with
 *    regenerable data and buy nothing.
 *
 * The split is applied to the plaintext file the SQLCipher codec produces /
 * consumes, never to the live database: export delegates to
 * [SqlCipherDbCodec] (decrypt to plaintext) and then deletes the catalogue
 * rows from the plaintext copy; import deletes them from the incoming
 * plaintext before delegating (re-encrypt under the new device's
 * passphrase), so a payload can never resurrect the catalogue either. The
 * live DB on the old device keeps its catalogue; the restored DB opens
 * with an empty catalogue that the next sync repopulates.
 */
object AppStoreDbBackupCodec : DbBackupCodec {

    override fun exportDatabase(context: Context, dbName: String, password: String, outputFile: File) {
        SqlCipherDbCodec.exportDatabase(context, dbName, password, outputFile)
        if (outputFile.exists() && outputFile.length() > 0L) stripCatalog(outputFile)
    }

    override fun importDatabase(context: Context, dbName: String, password: String, inputFile: File) {
        if (inputFile.exists() && inputFile.length() > 0L) stripCatalog(inputFile)
        SqlCipherDbCodec.importDatabase(context, dbName, password, inputFile)
    }

    /**
     * Deletes every catalogue row from the plaintext SQLite file [plainDbFile]
     * and VACUUMs so the freed pages actually leave the backup payload.
     * User/trust tables are not touched. No-op when the file is missing or
     * carries no catalogue table (a backup made before the table existed).
     */
    internal fun stripCatalog(plainDbFile: File) {
        if (!plainDbFile.exists() || plainDbFile.length() == 0L) return
        SQLiteDatabase.openDatabase(plainDbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            val hasCatalog = db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name='CachedAppEntity'",
                null,
            ).use { it.moveToFirst() }
            if (!hasCatalog) return
            db.execSQL("DELETE FROM CachedAppEntity")
            db.execSQL("VACUUM")
        }
    }
}
