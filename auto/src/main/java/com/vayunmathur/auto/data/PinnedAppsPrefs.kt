package com.vayunmathur.auto.data

import android.content.Context
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Persists the car launcher's pinned dock: an ordered list of car-app
 * component ids (see `DiscoveredApp.id`), max 5.
 *
 * A single ordered delimited string, never a StringSet: sets lose the dock
 * order. Mirrors the `MessagingPrefs`/`MusicCapturePrefs` shape (device-level,
 * survives disconnects and restarts, fail-closed to empty). Stale ids (apps
 * no longer installed) are intersected out on load against the discovered set.
 */
object PinnedAppsPrefs {
    /** Max pinned apps in the car dock. Enforced on write. */
    const val MAX_PINNED = 5

    /** Ordered pinned ids; empty until the user pins something. */
    fun pinnedFlow(context: Context): Flow<List<String>> =
        DataStoreUtils.getInstance(context).stringFlow(KEY_PINNED).map { it.toIdList() }

    /** Synchronous snapshot for the car display's pin query. */
    fun pinnedNow(context: Context): List<String> =
        DataStoreUtils.getInstance(context).getString(KEY_PINNED)?.toIdList().orEmpty()

    /** Replaces the order wholesale, deduplicating and truncating to [MAX_PINNED]. */
    suspend fun setPinned(context: Context, ids: List<String>) {
        val clean = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_PINNED)
        DataStoreUtils.getInstance(context).setString(KEY_PINNED, clean.joinToString(SEPARATOR))
        CarLauncherState.setPinnedOrder(clean)
    }

    /**
     * Pins [id] at the end; no-op when full or already pinned. Returns false when rejected.
     *
     * The read-modify-write runs inside a single DataStore edit
     * ([DataStoreUtils.updateString]) rather than reading [pinnedNow]
     * first: [pinnedNow] is a mirror of the store collected on an IO
     * scope, so right after a write it can still hold the previous
     * value, and a following unpin/move computed from that stale
     * snapshot would silently resurrect the old order.
     */
    suspend fun pin(context: Context, id: String): Boolean {
        var pinned = false
        var updated: List<String>? = null
        DataStoreUtils.getInstance(context).updateString(KEY_PINNED) { raw ->
            val current = raw.orEmpty().toIdList()
            when {
                id in current -> {
                    pinned = true
                    updated = current
                    raw.orEmpty()
                }
                current.size >= MAX_PINNED -> raw.orEmpty()
                else -> {
                    pinned = true
                    val next = current + id
                    updated = next
                    next.joinToString(SEPARATOR)
                }
            }
        }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
        return pinned
    }

    /** Unpins [id]; no-op when absent. */
    suspend fun unpin(context: Context, id: String) {
        var updated: List<String>? = null
        DataStoreUtils.getInstance(context).updateString(KEY_PINNED) { raw ->
            val current = raw.orEmpty().toIdList()
            if (id in current) {
                val next = current - id
                updated = next
                next.joinToString(SEPARATOR)
            } else {
                raw.orEmpty()
            }
        }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
    }

    /**
     * Atomically pins or unpins [id] inside one DataStore edit so rapid taps
     * never act on a stale [pinnedNow] snapshot. Returns false only when trying
     * to pin past [MAX_PINNED].
     */
    suspend fun toggle(context: Context, id: String): Boolean {
        var accepted = false
        var updated: List<String>? = null
        DataStoreUtils.getInstance(context).updateString(KEY_PINNED) { raw ->
            val current = raw.orEmpty().toIdList()
            when {
                id in current -> {
                    accepted = true
                    val next = current - id
                    updated = next
                    next.joinToString(SEPARATOR)
                }
                current.size >= MAX_PINNED -> raw.orEmpty()
                else -> {
                    accepted = true
                    val next = current + id
                    updated = next
                    next.joinToString(SEPARATOR)
                }
            }
        }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
        return accepted
    }

    /** Moves [id] to [toIndex] within the pinned order; no-op when absent. */
    suspend fun move(context: Context, id: String, toIndex: Int) {
        var updated: List<String>? = null
        DataStoreUtils.getInstance(context).updateString(KEY_PINNED) { raw ->
            val current = raw.orEmpty().toIdList().toMutableList()
            if (!current.remove(id)) {
                raw.orEmpty()
            } else {
                current.add(toIndex.coerceIn(0, current.size), id)
                updated = current.toList()
                current.joinToString(SEPARATOR)
            }
        }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
    }

    /** Atomically moves [id] by [delta] positions inside one DataStore edit. */
    suspend fun moveBy(context: Context, id: String, delta: Int) {
        var updated: List<String>? = null
        DataStoreUtils.getInstance(context).updateString(KEY_PINNED) { raw ->
            val current = raw.orEmpty().toIdList().toMutableList()
            val index = current.indexOf(id)
            if (index < 0) {
                raw.orEmpty()
            } else {
                val target = (index + delta).coerceIn(0, current.size - 1)
                if (target == index) {
                    raw.orEmpty()
                } else {
                    current.removeAt(index)
                    current.add(target, id)
                    updated = current.toList()
                    current.joinToString(SEPARATOR)
                }
            }
        }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
    }

    private fun String.toIdList(): List<String> =
        split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_PINNED)

    private const val KEY_PINNED = "car_pinned_apps"
    private const val SEPARATOR = "\n"
}
