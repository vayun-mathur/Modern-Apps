package com.vayunmathur.photos.data

import android.content.Context
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow

/**
 * Single preferences owner for `:photos`.
 *
 * Delegates to the shared [DataStoreUtils] (`datastore_default.preferences_pb`),
 * which installs `ReplaceFileCorruptionHandler { emptyPreferences() }` so a
 * corrupt preferences file recovers cleanly to documented defaults instead of
 * crashing. All persisted keys for gallery layout, vault relock, indexing
 * markers, and live wallpaper route through this owner.
 */
class PhotosPrefs private constructor(private val store: DataStoreUtils) {

    fun columnCountSnapshot(default: Int = DEFAULT_COLUMN_COUNT): Int =
        (store.getLong(KEY_COLUMN_COUNT)?.toInt() ?: default)
            .coerceIn(MIN_COLUMN_COUNT, MAX_COLUMN_COUNT)

    suspend fun getColumnCountAwait(): Int? =
        store.getLongAwait(KEY_COLUMN_COUNT)?.toInt()?.coerceIn(MIN_COLUMN_COUNT, MAX_COLUMN_COUNT)

    suspend fun setColumnCount(columns: Int) {
        store.setLong(KEY_COLUMN_COUNT, columns.coerceIn(MIN_COLUMN_COUNT, MAX_COLUMN_COUNT).toLong())
    }

    fun booleanFlow(key: String, default: Boolean): Flow<Boolean> = store.booleanFlow(key, default)

    fun stringFlow(key: String): Flow<String> = store.stringFlow(key)

    fun getBoolean(key: String, default: Boolean): Boolean = store.getBoolean(key, default)

    suspend fun getBooleanAwait(key: String, default: Boolean = false): Boolean =
        store.getBooleanAwait(key, default)

    suspend fun setBoolean(key: String, value: Boolean) = store.setBoolean(key, value)

    fun getLong(key: String): Long? = store.getLong(key)

    suspend fun getLongAwait(key: String): Long? = store.getLongAwait(key)

    suspend fun setLong(key: String, value: Long) = store.setLong(key, value)

    fun getString(key: String): String? = store.getString(key)

    suspend fun getStringAwait(key: String): String? = store.getStringAwait(key)

    suspend fun setString(key: String, value: String) = store.setString(key, value)

    /** Singleton access and documented default bounds. */
    companion object {
        const val KEY_COLUMN_COUNT = "photos_column_count"
        const val DEFAULT_COLUMN_COUNT = 3
        const val MIN_COLUMN_COUNT = 2
        const val MAX_COLUMN_COUNT = 8

        fun get(context: Context): PhotosPrefs =
            PhotosPrefs(DataStoreUtils.getInstance(context.applicationContext))
    }
}
