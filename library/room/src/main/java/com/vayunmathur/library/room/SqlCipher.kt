package com.vayunmathur.library.room

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.log.NativeLoader
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.DatabaseMigrations
import com.vayunmathur.library.util.databases
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver
import java.io.File
import java.io.FileInputStream

@Volatile
private var sqlCipherLoaded = false
fun loadSqlCipher() {
    if (sqlCipherLoaded) return
    // Delegates to the shared guard (catches every Throwable, keeps its own
    // logging host-JVM-safe, treats an already-loaded report as success).
    // Depending on :library:log cannot cycle: that module has no dependencies
    // at all, and common-conventions-library already puts it on this module's
    // classpath, so no build-file change is needed. On failure the flag stays
    // false, so the next call retries — same contract as the hand-rolled try.
    if (NativeLoader.load("sqlcipher", TAG)) sqlCipherLoaded = true
}

private const val TAG = "SqlCipher"
private val keyInitLock = Any()

/** Quotes [value] as a SQL string literal: single quotes are doubled, per SQL rules. */
internal fun sqlStringLiteral(value: String): String = "'" + value.replace("'", "''") + "'"

/**
 * Reified convenience wrapper. Prefer obtaining databases through a
 * [RoomRepository] subclass rather than calling this directly — a follow-up
 * change restricts direct construction so every database has a single owner.
 */
inline fun <reified T : RoomDatabase> Context.buildDatabase(
    migrations: List<Migration>? = null,
    encryptionPassword: String? = null,
    dbName: String = "passwords-db",
    useDeviceProtectedStorage: Boolean = false
): T = buildDatabase(
    T::class.java,
    migrations,
    encryptionPassword,
    dbName,
    useDeviceProtectedStorage,
)

/**
 * Non-reified core builder (cached by database class). Takes the [dbClass]
 * explicitly so it can be called from generic code (e.g. [RoomRepository]) that
 * only has a `Class`/`KClass`. The reified overload above delegates here.
 */
fun <T : RoomDatabase> Context.buildDatabase(
    dbClass: Class<T>,
    migrations: List<Migration>? = null,
    encryptionPassword: String? = null,
    dbName: String = "passwords-db",
    useDeviceProtectedStorage: Boolean = false
): T {
    synchronized(databases) {
        @Suppress("UNCHECKED_CAST")
        databases[dbClass.kotlin]?.let { return it as T }
        val db = openRoomDatabase(dbClass, migrations, encryptionPassword, dbName, useDeviceProtectedStorage)
        databases[dbClass.kotlin] = db
        return db
    }
}

/**
 * Builds a database instance **without** touching the process-wide cache. Intended
 * for one-shot/auxiliary opens where the cached instance can't be reused — e.g. a
 * one-time legacy-migration read of an old, differently-named file of the same
 * class. Callers own the returned instance and must `close()` it. Kept in the
 * library so app modules never call the Room builder directly.
 */
fun <T : RoomDatabase> Context.buildDatabaseUncached(
    dbClass: Class<T>,
    migrations: List<Migration>? = null,
    encryptionPassword: String? = null,
    dbName: String = "passwords-db",
    useDeviceProtectedStorage: Boolean = false
): T = openRoomDatabase(dbClass, migrations, encryptionPassword, dbName, useDeviceProtectedStorage)

/** Shared build logic for [buildDatabase] and [buildDatabaseUncached] (no caching). */
private fun <T : RoomDatabase> Context.openRoomDatabase(
    dbClass: Class<T>,
    migrations: List<Migration>?,
    encryptionPassword: String?,
    dbName: String,
    useDeviceProtectedStorage: Boolean,
): T {
    loadSqlCipher()

    // Resolve migrations: explicit arg wins; otherwise read from the
    // database's companion object if it implements [DatabaseMigrations].
    val companionInstance = try {
        dbClass.getDeclaredField("Companion").apply { isAccessible = true }.get(null)
    } catch (_: NoSuchFieldException) {
        null
    } catch (_: IllegalAccessException) {
        null
    }
    val resolvedMigrations: List<Migration> = migrations
        ?: (companionInstance as? DatabaseMigrations)?.migrations
        ?: emptyList()
    val destructiveFrom: Set<Int> =
        (companionInstance as? DatabaseMigrations)?.destructiveMigrationFrom ?: emptySet()

    val targetContext = resolveStorageContext(dbName, useDeviceProtectedStorage)
    val password = encryptionPassword ?: loadOrCreateKeystorePassphrase(targetContext)

    encryptExistingDatabase(targetContext, dbName, password)

    // Only cache derived raw keys for auto-managed Keystore passphrases; never
    // persist keys derived from explicit user-entered passwords (e.g. vault).
    val rawKey =
        if (encryptionPassword == null) {
            synchronized(keyInitLock) {
                resolveAutoManagedDriverKey(
                    context = targetContext,
                    dbName = dbName,
                    password = password,
                    allowKdfDerivation = sqlCipherLoaded,
                )
            }
        } else {
            null
        }
    val driverKey = rawKey ?: password.toByteArray(Charsets.UTF_8)

    val builder =
        Room
            .databaseBuilder(
                targetContext,
                dbClass,
                dbName,
            ).addMigrations(*resolvedMigrations.toTypedArray())
    if (destructiveFrom.isNotEmpty()) {
        builder.fallbackToDestructiveMigrationFrom(true, *destructiveFrom.toIntArray())
    }

    builder.setDriver(SQLCipherDriver(driverKey, null, null))

    // Explicit user-password opens (and passphrase fallbacks) still run SQLCipher's
    // 256,000-iteration PBKDF2 on every connection open, so cap Room at a single
    // connection to avoid multiplying that cost across a multi-connection pool.
    // Auto-managed Keystore opens pass a cached 99-byte raw key + salt literal
    // (`x'<64hex><32hex>'`) that bypasses PBKDF2 (<1ms per open), keeping Room's
    // default WAL multi-connection pool for concurrent reads and writes.
    if (rawKey == null) {
        builder.setSingleConnectionPool()
    }

    return builder.build()
}

private fun Context.resolveStorageContext(
    dbName: String,
    useDeviceProtectedStorage: Boolean,
): Context {
    if (!useDeviceProtectedStorage) return this
    val deviceContext = createDeviceProtectedStorageContext()
    val sharedPrefsName = "secure_prefs" // Matches DatabaseHelper.sharedPrefsName
    if (!deviceContext.getDatabasePath(dbName).exists() && getDatabasePath(dbName).exists()) {
        deviceContext.moveDatabaseFrom(this, dbName)
    }
    val devicePrefsEmpty = deviceContext.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE).all.isEmpty()
    val credPrefsPresent = getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE).all.isNotEmpty()
    if (devicePrefsEmpty && credPrefsPresent) {
        deviceContext.moveSharedPreferencesFrom(this, sharedPrefsName)
    }
    return deviceContext
}

private fun loadOrCreateKeystorePassphrase(targetContext: Context): String =
    synchronized(keyInitLock) {
        val helper = DatabaseHelper(targetContext)
        if (!helper.isKeyGenerated()) {
            helper.generateKey()
            val cipher = helper.getCipherForEncryption()
            helper.createAndStorePassphrase(cipher)
        } else {
            val cipher = helper.getCipherForDecryption()
            helper.decryptPassphrase(cipher)
        }
    }

fun encryptExistingDatabase(context: Context, dbName: String, password: String) {
    loadSqlCipher()
    val dbFile = context.getDatabasePath(dbName)
    if (!dbFile.exists() || dbFile.length() < SQLITE_HEADER_BYTES) return

    val isEncrypted = try {
        FileInputStream(dbFile).use { fis ->
            val header = ByteArray(SQLITE_HEADER_BYTES)
            if (fis.read(header) != SQLITE_HEADER_BYTES) {
                true
            } else {
                !header.contentEquals(SQLITE_MAGIC)
            }
        }
    } catch (expected: java.io.IOException) {
        Log.status(TAG, "Failed to read database header; assuming encrypted", expected)
        true
    }

    if (isEncrypted) return

    // It's not encrypted. Let's encrypt it into a sibling temp file, then swap safely.
    val tempFile = context.getDatabasePath("${dbName}_temp")
    deleteFileAndSidecars(tempFile)
    tempFile.parentFile?.mkdirs()
    tempFile.createNewFile()

    try {
        val db = net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            "",
            null,
            net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READWRITE,
            null
        )
        try {
            db.rawExecSQL("PRAGMA cipher_compatibility = 4")
            db.rawExecSQL(
                "ATTACH DATABASE ${sqlStringLiteral(tempFile.absolutePath)} AS encrypted " +
                    "KEY ${sqlStringLiteral(password)}",
            )
            try {
                db.rawExecSQL("SELECT sqlcipher_export('encrypted')")
            } finally {
                runCatching { db.rawExecSQL("DETACH DATABASE encrypted") }
            }
        } finally {
            db.close()
        }

        swapEncryptedIntoPlace(tempFile, dbFile)
    } catch (expected: net.zetetic.database.sqlcipher.SQLiteNotADatabaseException) {
        Log.status(TAG, "Database is not a plain SQLite file; skipping encryption", expected)
    } finally {
        // No-op once swapEncryptedIntoPlace renamed tempFile into dbFile.
        deleteFileAndSidecars(tempFile)
    }
}

internal fun swapEncryptedIntoPlace(tempFile: File, dbFile: File) {
    val suffix = ".enc-bak-${java.util.UUID.randomUUID()}"
    val liveFiles = listOf(
        dbFile,
        File("${dbFile.path}-wal"),
        File("${dbFile.path}-shm"),
        File("${dbFile.path}-journal"),
    )
    val backedUp = mutableListOf<Pair<File, File>>()
    try {
        liveFiles.forEach { live ->
            if (!live.exists()) return@forEach
            val bak = File("${live.path}$suffix")
            if (!live.renameTo(bak)) {
                throw java.io.IOException("Failed to move ${live.path} aside during encryption")
            }
            backedUp += live to bak
        }
        if (!tempFile.renameTo(dbFile)) {
            throw java.io.IOException("Failed to move encrypted database into place")
        }
        listOf("-wal", "-shm", "-journal").forEach { ext ->
            val tmpSide = File("${tempFile.path}$ext")
            if (tmpSide.exists()) tmpSide.renameTo(File("${dbFile.path}$ext"))
        }
    } catch (e: Exception) {
        if (dbFile.exists() && backedUp.any { it.first == dbFile }) dbFile.delete()
        backedUp.asReversed().forEach { (live, bak) ->
            if (bak.exists()) bak.renameTo(live)
        }
        throw e
    }
    backedUp.forEach { (_, bak) -> bak.delete() }
}

private fun deleteFileAndSidecars(file: File) {
    file.delete()
    File("${file.path}-wal").delete()
    File("${file.path}-shm").delete()
    File("${file.path}-journal").delete()
}

private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.UTF_8)
private const val SQLITE_HEADER_BYTES = 16
