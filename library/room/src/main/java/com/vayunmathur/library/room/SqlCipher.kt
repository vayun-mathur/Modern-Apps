package com.vayunmathur.library.room

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.DatabaseMigrations
import com.vayunmathur.library.util.databases

private val keyInitLock = Any()

/**
 * Reified convenience wrapper. Prefer obtaining databases through a
 * [RoomRepository] subclass rather than calling this directly — a follow-up
 * change restricts direct construction so every database has a single owner.
 */
inline fun <reified T : RoomDatabase> Context.buildDatabase(
    migrations: List<Migration>? = null,
    encryptionPassword: String? = null,
    dbName: String = "passwords-db",
    useDeviceProtectedStorage: Boolean = false,
): T =
    buildDatabase(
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
    useDeviceProtectedStorage: Boolean = false,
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
    useDeviceProtectedStorage: Boolean = false,
): T = openRoomDatabase(dbClass, migrations, encryptionPassword, dbName, useDeviceProtectedStorage)

/** Shared build logic for [buildDatabase] and [buildDatabaseUncached] (no caching). */
private fun <T : RoomDatabase> Context.openRoomDatabase(
    dbClass: Class<T>,
    migrations: List<Migration>?,
    encryptionPassword: String?,
    dbName: String,
    useDeviceProtectedStorage: Boolean,
): T {
    // Resolve migrations: explicit arg wins; otherwise read from the
    // database's companion object if it implements [DatabaseMigrations].
    val companionInstance =
        try {
            dbClass.getDeclaredField("Companion").apply { isAccessible = true }.get(null)
        } catch (_: NoSuchFieldException) {
            null
        } catch (_: IllegalAccessException) {
            null
        }
    val resolvedMigrations: List<Migration> =
        migrations
            ?: (companionInstance as? DatabaseMigrations)?.migrations
            ?: emptyList()
    val destructiveFrom: Set<Int> =
        (companionInstance as? DatabaseMigrations)?.destructiveMigrationFrom ?: emptySet()

    val targetContext = resolveStorageContext(dbName, useDeviceProtectedStorage)
    migrateLegacySqlCipherIfNeeded(targetContext, dbName, encryptionPassword)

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

    builder.setDriver(AndroidSQLiteDriver())
    return builder.build()
}

private fun migrateLegacySqlCipherIfNeeded(
    targetContext: Context,
    dbName: String,
    encryptionPassword: String?,
) {
    val dbFile = targetContext.getDatabasePath(dbName)
    if (!SqlCipherMigrator.needsMigration(dbFile)) return
    synchronized(keyInitLock) {
        SqlCipherMigrator.migrateIfNeeded(
            dbFile = dbFile,
            passwordProvider = {
                encryptionPassword ?: loadExistingKeystorePassphrase(targetContext)
            },
            cachedRawKeyProvider =
                if (encryptionPassword == null) {
                    { salt ->
                        runCatching {
                            DatabaseHelper(targetContext).getCachedRawKey(dbName, salt.toLowerHex())
                        }.getOrNull()
                    }
                } else {
                    null
                },
            onMigrated =
                if (encryptionPassword == null) {
                    { runCatching { DatabaseHelper(targetContext).clearCachedRawKey(dbName) } }
                } else {
                    null
                },
        )
    }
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

private fun loadExistingKeystorePassphrase(targetContext: Context): String {
    val helper = DatabaseHelper(targetContext)
    if (!helper.isKeyGenerated()) {
        throw SqlCipherMigrationException("Keystore passphrase missing for encrypted database")
    }
    val cipher = helper.getCipherForDecryption()
    return helper.decryptPassphrase(cipher)
}
