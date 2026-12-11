package com.vayunmathur.todo.data

import androidx.room3.ColumnTypeConverter
import com.vayunmathur.library.log.Log
import kotlinx.serialization.json.Json

/** Room type converters that store string lists such as tags and blockers as JSON columns. */
class TodoConverters {
    @ColumnTypeConverter
    fun fromStringList(value: List<String>): String = Json.encodeToString(value)

    @ColumnTypeConverter
    fun toStringList(value: String): List<String> =
        runCatching { Json.decodeFromString<List<String>>(value) }
            .onFailure { Log.error(TAG, "failed to decode string list column", it) }
            .getOrDefault(emptyList())

    private companion object {
        const val TAG = "TodoConverters"
    }
}
