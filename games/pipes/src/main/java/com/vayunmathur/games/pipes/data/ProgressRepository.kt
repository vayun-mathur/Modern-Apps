package com.vayunmathur.games.pipes.data

import android.content.Context
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Unfinished boards, one encoded string per level id, so Back, the level arrows and
 * process death never lose a game in progress. Kept in their own prefs file (not
 * level_stats, whose size feeds the achievements) and capped to the [MAX_LEVELS] most
 * recently saved levels; a won or restarted level drops its entry.
 */
class ProgressRepository(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(levelId: String): String? =
        try {
            prefs.getString(key(levelId), null)
        } catch (e: ClassCastException) {
            Log.error(TAG, "Corrupt saved progress entry for $levelId; ignoring", e)
            null
        }

    fun save(
        levelId: String,
        encoded: String,
    ) {
        val order = (recent() - levelId) + levelId
        prefs.edit {
            putString(key(levelId), encoded)
            for (id in order.dropLast(MAX_LEVELS)) remove(key(id))
            putString(ORDER_KEY, encodeOrder(order.takeLast(MAX_LEVELS)))
        }
    }

    fun clear(levelId: String) {
        if (!prefs.contains(key(levelId))) return
        prefs.edit {
            remove(key(levelId))
            putString(ORDER_KEY, encodeOrder(recent() - levelId))
        }
    }

    private fun recent(): List<String> {
        val raw =
            try {
                prefs.getString(ORDER_KEY, null)
            } catch (e: ClassCastException) {
                Log.error(TAG, "Corrupt progress recency entry; resetting order", e)
                return emptyList()
            } ?: return emptyList()
        return try {
            val array = Json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
            array.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        } catch (e: SerializationException) {
            Log.error(TAG, "Failed to parse progress recency order; resetting order", e)
            emptyList()
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "Invalid progress recency order; resetting order", e)
            emptyList()
        }
    }

    private fun encodeOrder(ids: List<String>) = JsonArray(ids.map { JsonPrimitive(it) }).toString()

    private fun key(levelId: String) = "level_$levelId"

    /** Shared constants and helpers for ProgressRepository. */
    companion object {
        private const val TAG = "ProgressRepository"
        const val PREFS_NAME = "pipes_progress"
        private const val ORDER_KEY = "order"
        private const val MAX_LEVELS = 30
    }
}
