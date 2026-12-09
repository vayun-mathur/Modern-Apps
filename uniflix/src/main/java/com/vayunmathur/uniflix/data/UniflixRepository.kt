package com.vayunmathur.uniflix.data

import android.content.Context
import com.vayunmathur.library.room.RoomRepository
import kotlinx.coroutines.flow.Flow

/**
 * Single source of truth for Uniflix persisted state.
 *
 * Owns the one [UniflixDatabase] instance (via [RoomRepository]); ViewModels
 * read/write through here so they share one live view of the data.
 */
class UniflixRepository private constructor(context: Context) :
    RoomRepository<UniflixDatabase>(
        context,
        UniflixDatabase::class,
        UNIFLIX_DB_NAME,
        migrations = UniflixDatabase.migrations,
    ) {

    private val watchlistDao: WatchlistDao get() = db.watchlistDao()
    private val continueDao: ContinueWatchingDao get() = db.continueWatchingDao()
    private val listDao: UserListDao get() = db.userListDao()
    private val addonDao: AddonDao get() = db.addonDao()

    val watchlist: Flow<List<WatchlistEntry>> get() = watchlistDao.getAllFlow()
    val continueWatching: Flow<List<ContinueWatchingEntry>> get() = continueDao.getAllFlow()
    val userLists: Flow<List<UserList>> get() = listDao.getListsFlow()

    fun listItems(listId: Long): Flow<List<UserListItem>> = listDao.getItemsFlow(listId)
    fun notesFor(tmdbId: Int, mediaType: String): Flow<List<TitleNote>> =
        listDao.getNotesFlow(tmdbId, mediaType)

    suspend fun isWatchlisted(key: String): Boolean = watchlistDao.getByKey(key) != null
    suspend fun upsertWatchlist(value: WatchlistEntry) = watchlistDao.upsert(value)
    suspend fun removeWatchlist(key: String) = watchlistDao.deleteByKey(key)

    suspend fun savePosition(value: ContinueWatchingEntry) = continueDao.upsert(value)
    suspend fun positionFor(key: String): Long = continueDao.getPosition(key) ?: 0L
    suspend fun clearPosition(key: String) = continueDao.deleteByKey(key)

    suspend fun upsertList(value: UserList): Long = listDao.upsertList(value)

    /** Idempotent: filing the same title in the same list twice is a no-op. */
    suspend fun upsertListItem(value: UserListItem): Long = listDao.upsertItemIdempotent(value)

    suspend fun addToList(listId: Long, tmdbId: Int, mediaType: String, title: String, posterPath: String?): Long =
        listDao.upsertItemIdempotent(
            UserListItem(listId = listId, tmdbId = tmdbId, mediaType = mediaType, title = title, posterPath = posterPath),
        )

    /** Creates a new list with the title already filed in it; returns the new list id. */
    suspend fun createListAndAdd(
        name: String,
        tmdbId: Int,
        mediaType: String,
        title: String,
        posterPath: String?,
    ): Long = listDao.createListWithItem(
        name = name,
        createdAt = System.currentTimeMillis(),
        tmdbId = tmdbId,
        mediaType = mediaType,
        title = title,
        posterPath = posterPath,
    )

    suspend fun renameList(listId: Long, name: String) = listDao.renameList(listId, name)

    /** Deletes the list together with all of its items (no orphans). */
    suspend fun deleteList(value: UserList) = listDao.deleteListWithItems(value)
    suspend fun deleteListItem(value: UserListItem) = listDao.deleteItem(value)

    suspend fun upsertNote(value: TitleNote): Long = listDao.upsertNote(value)
    suspend fun deleteNote(value: TitleNote) = listDao.deleteNote(value)

    val addons: Flow<List<AddonEntity>> get() = addonDao.observeAllOrdered()
    val enabledAddons: Flow<List<AddonEntity>> get() = addonDao.observeEnabledOrdered()

    suspend fun upsertAddon(value: AddonEntity): Long = addonDao.upsert(value)

    /** Atomic install/update keyed by plugin id; see [AddonDao.installOrUpdate]. */
    suspend fun installAddon(value: AddonEntity): AddonInstallResult = addonDao.installOrUpdate(value)
    suspend fun addonById(dbId: Long): AddonEntity? = addonDao.getById(dbId)
    suspend fun addonByManifestUrl(manifestUrl: String): AddonEntity? =
        addonDao.getByManifestUrl(manifestUrl)
    suspend fun addonByAddonId(addonId: String): AddonEntity? =
        addonDao.getByAddonId(addonId)
    suspend fun addonCount(): Int = addonDao.count()
    suspend fun deleteAddon(dbId: Long) = addonDao.deleteById(dbId)
    suspend fun setAddonEnabled(dbId: Long, enabled: Boolean) = addonDao.setEnabled(dbId, enabled)
    suspend fun swapAddonPriorities(firstDbId: Long, secondDbId: Long) =
        addonDao.swapPriorities(firstDbId, secondDbId)

    /** Priority for a newly installed addon: one past the current maximum. */
    suspend fun nextAddonPriority(): Int = (addonDao.maxPriority() ?: -1) + 1
    suspend fun setAddonError(dbId: Long, error: String?) = addonDao.setError(dbId, error)
    suspend fun setAddonConfig(dbId: Long, config: String) = addonDao.setConfig(dbId, config)

    /** Targeted JS re-import write; returns 0 when the row was deleted mid-import. */
    suspend fun updateAddonJsPlugin(
        dbId: Long,
        manifestUrl: String,
        addonId: String,
        name: String,
        version: String,
        jsSource: String,
        updatedAt: Long,
    ): Int = addonDao.updateJsPlugin(dbId, manifestUrl, addonId, name, version, jsSource, updatedAt)

    /** Targeted refresh write; returns 0 when the row was deleted mid-refresh. */
    suspend fun updateAddonManifestIdentity(
        dbId: Long,
        manifestUrl: String,
        baseUrl: String,
        addonId: String,
        name: String,
        version: String,
        updatedAt: Long,
    ): Int = addonDao.updateManifestIdentity(dbId, manifestUrl, baseUrl, addonId, name, version, updatedAt)

    /** Shared constants and helpers for UniflixRepository. */
    companion object {
        @Volatile
        private var instance: UniflixRepository? = null

        fun get(context: Context): UniflixRepository =
            instance ?: synchronized(this) {
                instance ?: UniflixRepository(context).also { instance = it }
            }

        /** Test seam: drop the singleton so the next [get] re-resolves its database. */
        internal fun resetInstanceForTest() {
            synchronized(this) { instance = null }
        }
    }
}

/** Stable join key for a title (optionally a specific episode). */
fun watchKey(tmdbId: Int, mediaType: String, season: Int = 0, episode: Int = 0): String =
    "$mediaType:$tmdbId:$season:$episode"
