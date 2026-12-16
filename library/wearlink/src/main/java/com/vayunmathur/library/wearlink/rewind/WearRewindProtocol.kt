package com.vayunmathur.library.wearlink.rewind

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object WearRewindProtocol {
    const val SEGMENTS_PATH = "/rewind/segments"
    const val MAX_SEGMENTS = 200
    const val MAX_TEXT_CHARS = 2000
    val json: Json = Json { ignoreUnknownKeys = true }
}

@Serializable
data class WearRewindSegment(
    val syncId: String,
    val startedAt: Long = 0,
    val text: String = "",
    val speaker: String = "Speaker 1",
    val conversationId: String = "",
)

@Serializable
data class WearRewindSnapshot(
    val generatedAtMillis: Long = 0,
    val segments: List<WearRewindSegment> = emptyList(),
    val truncated: Boolean = false,
)
