package com.vayunmathur.rewind.data

import android.content.Context
import com.vayunmathur.library.wearlink.rewind.WearRewindSegment
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class WearRewindStore private constructor(filesDir: File) {
    private val file = File(filesDir, "wear-rewind.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val _segments = MutableStateFlow(load())
    val segments: StateFlow<List<WearRewindSegment>> = _segments.asStateFlow()

    private fun load(): List<WearRewindSegment> =
        runCatching { json.decodeFromString<List<WearRewindSegment>>(file.readText()) }.getOrDefault(emptyList())

    @Synchronized
    fun add(segment: WearRewindSegment) {
        _segments.value = (_segments.value.filterNot { it.syncId == segment.syncId } + segment).takeLast(500)
        runCatching { file.writeText(json.encodeToString(_segments.value)) }
    }

    @Synchronized
    fun clear() {
        _segments.value = emptyList()
        runCatching { file.delete() }
    }

    companion object {
        @Volatile private var instance: WearRewindStore? = null
        fun get(context: Context): WearRewindStore =
            instance ?: synchronized(this) {
                instance ?: WearRewindStore(context.applicationContext.filesDir).also { instance = it }
            }
    }
}
