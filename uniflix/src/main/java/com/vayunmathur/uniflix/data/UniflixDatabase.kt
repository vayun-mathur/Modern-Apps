package com.vayunmathur.uniflix.data

import androidx.room3.ColumnTypeConverters
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Delete
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import android.content.Context
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.DefaultConverters
import kotlinx.coroutines.flow.Flow

/** A TMDB title saved to the watchlist. */
@Entity
data class WatchlistEntry(
    @PrimaryKey val key: String,
    val tmdbId: Int,
    val mediaType: String,
    val title: String,
    val posterPath: String?,
    val addedAt: Long,
)

/** Resume position per title (per episode for series). */
@Entity
data class ContinueWatchingEntry(
    @PrimaryKey val key: String,
    val tmdbId: Int,
    val mediaType: String,
    val title: String,
    val posterPath: String?,
    val season: Int = 0,
    val episode: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = 0L,
)

/** A user-created list. */
@Entity
data class UserList(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAt: Long,
)

/** A TMDB title filed in a user list. */
@Entity
data class UserListItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val listId: Long,
    val tmdbId: Int,
    val mediaType: String,
    val title: String,
    val posterPath: String?,
    val position: Int = 0,
)

/** A local note/comment on a title. */
@Entity
data class TitleNote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val tmdbId: Int,
    val mediaType: String,
    val body: String,
    val score: Int = 0,
    val createdAt: Long = 0L,
)

/** Contract for watchlist dao. */
@Dao
interface WatchlistDao {
    @Query("SELECT * FROM WatchlistEntry ORDER BY addedAt DESC")
    fun getAllFlow(): Flow<List<WatchlistEntry>>

    @Query("SELECT * FROM WatchlistEntry WHERE `key` = :key")
    suspend fun getByKey(key: String): WatchlistEntry?

    @Upsert
    suspend fun upsert(value: WatchlistEntry)

    @Query("DELETE FROM WatchlistEntry WHERE `key` = :key")
    suspend fun deleteByKey(key: String)
}

/** Contract for continue watching dao. */
@Dao
interface ContinueWatchingDao {
    @Query("SELECT * FROM ContinueWatchingEntry ORDER BY updatedAt DESC")
    fun getAllFlow(): Flow<List<ContinueWatchingEntry>>

    @Query("SELECT positionMs FROM ContinueWatchingEntry WHERE `key` = :key")
    suspend fun getPosition(key: String): Long?

    @Upsert
    suspend fun upsert(value: ContinueWatchingEntry)

    @Query("DELETE FROM ContinueWatchingEntry WHERE `key` = :key")
    suspend fun deleteByKey(key: String)
}

/** Contract for user list dao. */
@Dao
interface UserListDao {
    @Query("SELECT * FROM UserList ORDER BY createdAt ASC")
    fun getListsFlow(): Flow<List<UserList>>

    @Query("SELECT * FROM UserListItem WHERE listId = :listId ORDER BY position ASC")
    fun getItemsFlow(listId: Long): Flow<List<UserListItem>>

    @Upsert
    suspend fun upsertList(value: UserList): Long

    @Upsert
    suspend fun upsertItem(value: UserListItem): Long

    @Query("SELECT * FROM UserListItem WHERE listId = :listId AND tmdbId = :tmdbId AND mediaType = :mediaType LIMIT 1")
    suspend fun getItem(listId: Long, tmdbId: Int, mediaType: String): UserListItem?

    @Query("DELETE FROM UserListItem WHERE listId = :listId")
    suspend fun deleteItemsForList(listId: Long)

    @Query("UPDATE UserList SET name = :name WHERE id = :listId")
    suspend fun renameList(listId: Long, name: String)

    /**
     * Idempotent add: a title already filed in the list is returned as-is
     * instead of inserting a duplicate row. No schema uniqueness exists
     * (the DB version is owned elsewhere), so the existence check and the
     * insert run in one transaction.
     */
    @Transaction
    suspend fun upsertItemIdempotent(value: UserListItem): Long {
        val existing = getItem(value.listId, value.tmdbId, value.mediaType)
        if (existing != null) return existing.id
        return upsertItem(value)
    }

    /** Deletes the list and every item filed in it, atomically. */
    @Transaction
    suspend fun deleteListWithItems(value: UserList) {
        deleteItemsForList(value.id)
        deleteList(value)
    }

    /** Creates a list and files one title in it, atomically; returns the new list id. */
    @Transaction
    suspend fun createListWithItem(
        name: String,
        createdAt: Long,
        tmdbId: Int,
        mediaType: String,
        title: String,
        posterPath: String?,
    ): Long {
        val listId = upsertList(UserList(name = name, createdAt = createdAt))
        upsertItem(
            UserListItem(
                listId = listId,
                tmdbId = tmdbId,
                mediaType = mediaType,
                title = title,
                posterPath = posterPath,
            ),
        )
        return listId
    }

    @Delete
    suspend fun deleteList(value: UserList)

    @Delete
    suspend fun deleteItem(value: UserListItem)

    @Query("SELECT * FROM TitleNote WHERE tmdbId = :tmdbId AND mediaType = :mediaType ORDER BY createdAt DESC")
    fun getNotesFlow(tmdbId: Int, mediaType: String): Flow<List<TitleNote>>

    @Upsert
    suspend fun upsertNote(value: TitleNote): Long

    @Delete
    suspend fun deleteNote(value: TitleNote)
}

/** On-device database file name for the Uniflix Room database. */
const val UNIFLIX_DB_NAME = "uniflix-db"

/** Backup config shared by [com.vayunmathur.uniflix.platform.AppBackupAgent]. */
fun uniflixDbConfigs(context: Context): List<Pair<String, String>> {
    // On a restore target no key exists yet (secure_prefs is excluded from
    // backup by design): mint the passphrase the same way the database
    // builder does on first open, so the codec can re-encrypt under it and
    // the first real open decrypts with that same passphrase. On the backup
    // source the existing passphrase is returned unchanged. Mirrors notes'
    // AppBackupAgent.
    val helper = DatabaseHelper(context)
    val passphrase =
        if (helper.isKeyGenerated()) {
            helper.getPassphrase()
        } else {
            helper.generateKey()
            helper.createAndStorePassphrase(helper.getCipherForEncryption())
        }
    return listOf(UNIFLIX_DB_NAME to passphrase)
}

/** Local-only watch state: watchlist, resume positions, lists, notes. No server sync. */
@ColumnTypeConverters(DefaultConverters::class)
@Database(
    entities = [
        WatchlistEntry::class,
        ContinueWatchingEntry::class,
        UserList::class,
        UserListItem::class,
        TitleNote::class,
        AddonEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class UniflixDatabase : RoomDatabase() {
    abstract fun watchlistDao(): WatchlistDao
    abstract fun continueWatchingDao(): ContinueWatchingDao
    abstract fun userListDao(): UserListDao
    abstract fun addonDao(): AddonDao

    /** Shared constants and helpers for UniflixDatabase. */
    companion object : com.vayunmathur.library.util.DatabaseMigrations {
        override val migrations = listOf(
            object : Migration(1, 2) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    // Addons are new in the public app, so the table starts
                    // empty on every upgrade from the catalog-only v1.
                    // v2 shape only: kind/jsSource arrive in Migration(2, 3).
                    // An earlier shipped 1->2 already created them, so 2->3
                    // below tolerates columns that already exist.
                    connection.execSQL(
                        "CREATE TABLE IF NOT EXISTS AddonEntity (" +
                            "dbId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "manifestUrl TEXT NOT NULL, " +
                            "baseUrl TEXT NOT NULL, " +
                            "addonId TEXT NOT NULL, " +
                            "name TEXT NOT NULL, " +
                            "version TEXT NOT NULL, " +
                            "enabled INTEGER NOT NULL, " +
                            "priority INTEGER NOT NULL, " +
                            "configJson TEXT NOT NULL, " +
                            "lastError TEXT, " +
                            "updatedAt INTEGER NOT NULL)"
                    )
                }
            },
            object : Migration(2, 3) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    // Installable JavaScript plugins: kind + embedded source.
                    // Existing rows stay `http` URL addons.
                    // Devices that crossed the shipped 1->2 already have
                    // these columns; only add the ones that are missing.
                    val existing = mutableSetOf<String>()
                    connection.prepare("PRAGMA table_info(AddonEntity)").use { stmt ->
                        while (stmt.step()) existing += stmt.getText(1)
                    }
                    if ("kind" !in existing) {
                        connection.execSQL(
                            "ALTER TABLE AddonEntity ADD COLUMN kind TEXT NOT NULL DEFAULT 'http'",
                        )
                    }
                    if ("jsSource" !in existing) {
                        connection.execSQL(
                            "ALTER TABLE AddonEntity ADD COLUMN jsSource TEXT NOT NULL DEFAULT ''",
                        )
                    }
                }
            },
            object : Migration(3, 4) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    // One row per plugin id: drop duplicate addonId rows,
                    // keeping the lowest dbId (the original install, with
                    // its config/priority), then enforce it with a unique
                    // index matching the entity declaration.
                    connection.execSQL(
                        "DELETE FROM AddonEntity WHERE dbId NOT IN " +
                            "(SELECT MIN(dbId) FROM AddonEntity GROUP BY addonId)",
                    )
                    connection.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_AddonEntity_addonId` " +
                            "ON `AddonEntity` (`addonId`)",
                    )
                }
            },
        )
    }
}
