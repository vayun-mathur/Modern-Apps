package com.vayunmathur.news.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A user-defined saved feed filtered by a boolean [CuratedFeedQuery].
 * Persisted as a JSON list in `NewsPrefs` (`news` DataStore, backed up).
 */
@Serializable
data class CuratedFeed(
    val id: String,
    val name: String,
    val query: String,
    val createdAt: Long = 0L,
)

/** Non-throwing JSON codec for persisted [CuratedFeed] lists. */
object CuratedFeedCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(raw: String?): List<CuratedFeed> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json
                .decodeFromString<List<CuratedFeed>>(raw)
                .filter { it.id.isNotBlank() && it.name.isNotBlank() && it.query.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun encode(feeds: List<CuratedFeed>): String = json.encodeToString(feeds)
}
