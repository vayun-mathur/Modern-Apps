package com.vayunmathur.todo.data

import android.content.Context
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.todo.domain.SortMode
import com.vayunmathur.todo.domain.TodoView
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/** Batched startup preferences read from a single DataStore snapshot. */
data class StartupSettings(
    val defaultView: TodoView,
    val defaultSort: SortMode,
    val showCompleted: Boolean,
)

/** App preferences, in the shared `datastore_default` file the backup rules already carry. */
class TodoSettings(context: Context) {
    private val store = DataStoreUtils.getInstance(context.applicationContext)

    private fun string(key: String, default: String): Flow<String> =
        store.stringFlow(key).onStart { emit(store.getStringAwait(key) ?: default) }

    val defaultView: Flow<TodoView> = string(KEY_DEFAULT_VIEW, TodoView.Today.key).map { TodoView.fromKey(it) }
    val defaultSort: Flow<SortMode> = string(KEY_DEFAULT_SORT, SortMode.MANUAL.name)
        .map { runCatching { SortMode.valueOf(it) }.getOrDefault(SortMode.MANUAL) }
    val showCompleted: Flow<Boolean> = store.booleanFlow(KEY_SHOW_COMPLETED, true)

    /** Reads startup preferences (`defaultView`, `defaultSort`, `showCompleted`) in one DataStore read. */
    suspend fun startupSnapshot(): StartupSettings {
        val snap = store.snapshot()
        return StartupSettings(
            defaultView = TodoView.fromKey(snap.getString(KEY_DEFAULT_VIEW) ?: TodoView.Today.key),
            defaultSort = runCatching {
                SortMode.valueOf(snap.getString(KEY_DEFAULT_SORT) ?: SortMode.MANUAL.name)
            }.getOrDefault(SortMode.MANUAL),
            showCompleted = snap.getBoolean(KEY_SHOW_COMPLETED, true),
        )
    }
    val digestEnabled: Flow<Boolean> = store.booleanFlow(KEY_DIGEST, false)

    /** Minutes after midnight for the daily digest, clamped against corrupt persisted values. */
    val digestMinutes: Flow<Long> = store.longFlow(KEY_DIGEST_MINUTES, DEFAULT_DIGEST_MINUTES)
        .map { clampDigestMinutes(it) }
    val calendarMirror: Flow<Boolean> = store.booleanFlow(KEY_CALENDAR_MIRROR, false)

    /** Epoch ms of the last relay call from everysync, 0 when never. */
    val lastSyncAt: Flow<Long> = store.longFlow(KEY_LAST_SYNC, 0L)
        .map { it.coerceAtLeast(0L) }

    suspend fun setDefaultView(view: TodoView) = store.setString(KEY_DEFAULT_VIEW, view.key)
    suspend fun setDefaultSort(sort: SortMode) = store.setString(KEY_DEFAULT_SORT, sort.name)
    suspend fun setShowCompleted(value: Boolean) = store.setBoolean(KEY_SHOW_COMPLETED, value)
    suspend fun setDigestEnabled(value: Boolean) = store.setBoolean(KEY_DIGEST, value)
    suspend fun setDigestMinutes(value: Long) = store.setLong(KEY_DIGEST_MINUTES, clampDigestMinutes(value))
    suspend fun setCalendarMirror(value: Boolean) = store.setBoolean(KEY_CALENDAR_MIRROR, value)
    suspend fun markSynced(at: Long = System.currentTimeMillis()) = store.setLongIfGreater(KEY_LAST_SYNC, at)

    /**
     * Re-seeds every user-facing setting to its default (the values the
     * flows above fall back to). Written explicitly rather than removed:
     * the string flows are `mapNotNull` flows, so deleting a key would
     * emit nothing and the screen would keep showing the old value.
     *
     * Preserves [KEY_LAST_SYNC]: that is sync bookkeeping, not a setting.
     * Tasks, lists and every other key in the shared store are untouched.
     */
    suspend fun resetAll() {
        setDefaultView(TodoView.Today)
        setDefaultSort(SortMode.MANUAL)
        setShowCompleted(true)
        setDigestEnabled(false)
        setDigestMinutes(DEFAULT_DIGEST_MINUTES)
        setCalendarMirror(false)
    }

    suspend fun digestEnabledNow(): Boolean = digestEnabled.first()
    suspend fun digestMinutesNow(): Long = digestMinutes.first()
    suspend fun calendarMirrorNow(): Boolean = calendarMirror.first()

    /** DataStore keys and defaults for todo preferences. */
    companion object {
        private const val KEY_DEFAULT_VIEW = "todo_default_view"
        private const val KEY_DEFAULT_SORT = "todo_default_sort"
        private const val KEY_SHOW_COMPLETED = "todo_show_completed"
        private const val KEY_DIGEST = "todo_digest"
        private const val KEY_DIGEST_MINUTES = "todo_digest_minutes"
        private const val KEY_CALENDAR_MIRROR = "todo_calendar_mirror"
        private const val KEY_LAST_SYNC = "todo_last_sync"
        const val DEFAULT_DIGEST_MINUTES = 8L * 60
        const val MAX_DIGEST_MINUTES = 24L * 60 - 1

        /** Clamps persisted/external digest minutes to a valid time of day (`0..1439`). */
        fun clampDigestMinutes(minutes: Long): Long =
            if (minutes in 0L..MAX_DIGEST_MINUTES) minutes else DEFAULT_DIGEST_MINUTES
    }
}
