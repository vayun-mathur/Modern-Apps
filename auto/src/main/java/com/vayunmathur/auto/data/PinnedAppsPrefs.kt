package com.vayunmathur.auto.data

import android.content.Context
import com.vayunmathur.auto.platform.CarLauncherState
import kotlinx.coroutines.flow.Flow

/**
 * Persists the car launcher's pinned dock: an ordered list of car-app
 * component ids (see `DiscoveredApp.id`), max [MAX_PINNED].
 *
 * Delegates all storage and corruption recovery to [AutoPrefs] so `:auto` has
 * one preferences owner in `data/`. Stale ids (apps no longer installed) are
 * intersected out on load against the discovered set.
 */
object PinnedAppsPrefs {
    /** Max pinned apps in the car dock. Enforced on read and write. */
    const val MAX_PINNED = AutoPrefs.MAX_PINNED

    /** Ordered pinned ids; empty until the user pins something. */
    fun pinnedFlow(context: Context): Flow<List<String>> = AutoPrefs.pinnedFlow(context)

    /** Synchronous snapshot for the car display's pin query. */
    fun pinnedNow(context: Context): List<String> = AutoPrefs.pinnedNow(context)

    /** Replaces the order wholesale, deduplicating and truncating to [MAX_PINNED]. */
    suspend fun setPinned(
        context: Context,
        ids: List<String>,
    ) {
        val clean = AutoPrefs.setPinned(context, ids)
        CarLauncherState.setPinnedOrder(clean)
    }

    /**
     * Pins [id] at the end; no-op when full or already pinned. Returns false when rejected.
     *
     * Runs inside a single atomic DataStore edit via [AutoPrefs.updatePinned].
     */
    suspend fun pin(
        context: Context,
        id: String,
    ): Boolean {
        val trimmed = id.trim()
        if (trimmed.isEmpty()) return false
        var pinned = false
        val updated =
            AutoPrefs.updatePinned(context) { current ->
                when {
                    trimmed in current -> {
                        pinned = true
                        current
                    }
                    current.size >= MAX_PINNED -> null
                    else -> {
                        pinned = true
                        current + trimmed
                    }
                }
            }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
        return pinned
    }

    /** Unpins [id]; no-op when absent. */
    suspend fun unpin(
        context: Context,
        id: String,
    ) {
        val updated =
            AutoPrefs.updatePinned(context) { current ->
                if (id in current) current - id else null
            }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
    }

    /**
     * Atomically pins or unpins [id] inside one DataStore edit so rapid taps
     * never act on a stale [pinnedNow] snapshot. Returns false only when trying
     * to pin past [MAX_PINNED] or for a blank id.
     */
    suspend fun toggle(
        context: Context,
        id: String,
    ): Boolean {
        val trimmed = id.trim()
        if (trimmed.isEmpty()) return false
        var accepted = false
        val updated =
            AutoPrefs.updatePinned(context) { current ->
                when {
                    trimmed in current -> {
                        accepted = true
                        current - trimmed
                    }
                    current.size >= MAX_PINNED -> null
                    else -> {
                        accepted = true
                        current + trimmed
                    }
                }
            }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
        return accepted
    }

    /** Moves [id] to [toIndex] within the pinned order; no-op when absent. */
    suspend fun move(
        context: Context,
        id: String,
        toIndex: Int,
    ) {
        val updated =
            AutoPrefs.updatePinned(context) { current ->
                val mutable = current.toMutableList()
                if (!mutable.remove(id)) {
                    null
                } else {
                    mutable.add(toIndex.coerceIn(0, mutable.size), id)
                    mutable.toList()
                }
            }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
    }

    /** Atomically moves [id] by [delta] positions inside one DataStore edit. */
    suspend fun moveBy(
        context: Context,
        id: String,
        delta: Int,
    ) {
        val updated =
            AutoPrefs.updatePinned(context) { current ->
                val mutable = current.toMutableList()
                val index = mutable.indexOf(id)
                if (index < 0) {
                    null
                } else {
                    val target = (index + delta).coerceIn(0, mutable.size - 1)
                    if (target == index) {
                        null
                    } else {
                        mutable.removeAt(index)
                        mutable.add(target, id)
                        mutable.toList()
                    }
                }
            }
        updated?.let { CarLauncherState.setPinnedOrder(it) }
    }
}
