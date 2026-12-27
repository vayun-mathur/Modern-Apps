package com.vayunmathur.podcasts.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.util.Locale

/**
 * Pure, non-throwing parser for the first-party static podcast dataset served at
 * `https://static.maproj.org/podcasts/v1/`:
 * - `catalog.json` — categories + show directory
 * - `categories.json` — standalone categories index
 * - `feeds/{id}.json` — per-show metadata + episodes + inline chapters
 * - `latest.json` — combined latest episodes index across catalog shows
 */
object ServerCatalogParser {
    private val json = Json { ignoreUnknownKeys = true }

    /** Fast prefix scan for `"generated_at"` before parsing the full catalog document. */
    fun generatedAtStamp(text: String): String? {
        val prefix = text.substring(0, minOf(text.length, STAMP_SCAN_CHARS))
        val key = prefix.indexOf("\"generated_at\"")
        if (key < 0) return null
        val colon = prefix.indexOf(':', key)
        if (colon < 0) return null
        val start = prefix.indexOf('"', colon)
        if (start < 0) return null
        val end = prefix.indexOf('"', start + 1)
        if (end < 0) return null
        return prefix.substring(start + 1, end).takeIf { it.isNotEmpty() }
    }

    /** Parses `https://static.maproj.org/podcasts/v1/catalog.json`. */
    fun parseCatalog(
        text: String,
        feedUrlForId: (String) -> String,
    ): ServerCatalog? {
        val root = parseObject(text) ?: return null
        val generatedAt = root.str("generated_at")
        val categories =
            root["categories"]
                ?.let { runCatching { it.jsonArray }.getOrNull() }
                ?.mapNotNull { parseCategory(it) }
                ?: emptyList()
        val shows =
            root["shows"]
                ?.let { runCatching { it.jsonArray }.getOrNull() }
                ?.mapNotNull { parseShow(it, feedUrlForId) }
                ?: emptyList()
        val derivedCategories =
            categories.ifEmpty {
                shows
                    .flatMap { it.categories }
                    .groupingBy { it }
                    .eachCount()
                    .entries
                    .sortedByDescending { it.value }
                    .map { (name, count) ->
                        CatalogCategory(id = name.lowercase(Locale.US), name = name, showCount = count)
                    }
            }
        return ServerCatalog(generatedAt = generatedAt, categories = derivedCategories, shows = shows)
    }

    /** Parses `https://static.maproj.org/podcasts/v1/categories.json`. */
    fun parseCategories(text: String): List<CatalogCategory> {
        val root = parseObject(text) ?: return emptyList()
        val array = root["categories"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        return array.mapNotNull(::parseCategory)
    }

    /** Parses `https://static.maproj.org/podcasts/v1/feeds/{id}.json`. */
    fun parseFeedSnapshot(
        text: String,
        feedUrlForId: (String) -> String,
    ): ServerFeedSnapshot? {
        val root = parseObject(text) ?: return null
        val showObj = root["show"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: root
        val show = parseShow(showObj, feedUrlForId) ?: return null
        val episodesArray = root["episodes"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: JsonArray(emptyList())
        val episodes = episodesArray.mapNotNull { parseEpisode(it, show.artworkUrl) }
        return ServerFeedSnapshot(
            generatedAt = root.str("generated_at"),
            show = show,
            episodes = episodes,
        )
    }

    /** Parses `https://static.maproj.org/podcasts/v1/latest.json` into `(showId, episode)` pairs. */
    fun parseLatest(text: String): List<Pair<String, ParsedEpisode>> {
        val root = parseObject(text) ?: return emptyList()
        val array = root["episodes"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        return array.mapNotNull { elem ->
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
            val showId = obj.str("show_id") ?: return@mapNotNull null
            val episode = parseEpisode(obj, fallbackArtwork = null) ?: return@mapNotNull null
            showId to episode
        }
    }

    private fun parseCategory(element: JsonElement): CatalogCategory? {
        val obj = runCatching { element.jsonObject }.getOrNull() ?: return null
        val id = obj.str("id") ?: obj.str("name")?.lowercase(Locale.US) ?: return null
        val name = obj.str("name") ?: id
        val count = obj.intVal("show_count") ?: obj.intVal("count") ?: 0
        return CatalogCategory(id = id, name = name, showCount = count.coerceAtLeast(0))
    }

    private fun parseShow(
        element: JsonElement,
        feedUrlForId: (String) -> String,
    ): CatalogShow? {
        val obj = runCatching { element.jsonObject }.getOrNull() ?: return null
        val id = obj.str("id") ?: return null
        val title = obj.str("title") ?: return null
        val categories =
            (obj["categories"] as? JsonArray)?.mapNotNull {
                (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { c -> c.isNotEmpty() }
            } ?: emptyList()
        val explicitFeed = obj.str("feed_url")?.takeIf(PlaybackDomain::isHttpUrl)
        return CatalogShow(
            id = id,
            title = title,
            author = obj.str("author").orEmpty(),
            description = PlaybackDomain.stripShowNotesHtml(obj.str("description").orEmpty()),
            artworkUrl = obj.str("artwork_url")?.takeIf(PlaybackDomain::isHttpUrl),
            categories = categories,
            language = obj.str("language"),
            feedJsonUrl = explicitFeed ?: feedUrlForId(id),
            latestEpisodeAtMillis = parseTimestamp(obj["latest_episode_at"]),
            episodeCount = (obj.intVal("episode_count") ?: 0).coerceAtLeast(0),
        )
    }

    private fun parseEpisode(
        element: JsonElement,
        fallbackArtwork: String?,
    ): ParsedEpisode? {
        val obj = runCatching { element.jsonObject }.getOrNull() ?: return null
        val audioUrl = obj.str("audio_url")?.takeIf(PlaybackDomain::isHttpUrl) ?: return null
        val title = obj.str("title") ?: return null
        val guid = obj.str("id") ?: obj.str("guid") ?: audioUrl
        val durationMs =
            obj.longVal("duration_ms")
                ?: obj.longVal("duration_sec")?.let { it * 1_000L }
                ?: ChaptersParser.parseTimecodeMs(obj.str("duration"))
                ?: 0L
        val chapters = parseInlineChapters(obj["chapters"])
        return ParsedEpisode(
            guid = guid,
            title = title,
            description = PlaybackDomain.stripShowNotesHtml(obj.str("description").orEmpty()),
            audioUrl = audioUrl,
            audioMimeType = obj.str("audio_mime") ?: "audio/mpeg",
            fileSizeBytes = (obj.longVal("file_size_bytes") ?: 0L).coerceAtLeast(0L),
            artworkUrl = obj.str("artwork_url")?.takeIf(PlaybackDomain::isHttpUrl) ?: fallbackArtwork,
            publishedAtMillis = parseTimestamp(obj["published_at"]),
            durationMs = durationMs.coerceAtLeast(0L),
            episodeNumber = obj.intVal("episode_number"),
            seasonNumber = obj.intVal("season_number"),
            chaptersUrl = obj.str("chapters_url")?.takeIf(PlaybackDomain::isHttpUrl),
            chapters = chapters,
        )
    }

    private fun parseInlineChapters(element: JsonElement?): List<ChapterMark> {
        val array = element as? JsonArray ?: return emptyList()
        val parsed =
            array.mapNotNull { item ->
                val obj = runCatching { item.jsonObject }.getOrNull() ?: return@mapNotNull null
                val startMs =
                    obj.longVal("start_ms")
                        ?: (obj["start_sec"] as? JsonPrimitive)
                            ?.contentOrNull
                            ?.toDoubleOrNull()
                            ?.let { (it * 1_000.0).toLong() }
                        ?: return@mapNotNull null
                val title = obj.str("title") ?: PlaybackDomain.formatDuration(startMs)
                ChapterMark(
                    title = title,
                    startMs = startMs.coerceAtLeast(0L),
                    endMs = obj.longVal("end_ms"),
                    url = obj.str("url")?.takeIf(PlaybackDomain::isHttpUrl),
                    imageUrl = obj.str("image_url")?.takeIf(PlaybackDomain::isHttpUrl),
                )
            }
        return ChaptersParser.normalizeChapters(parsed)
    }

    private fun parseObject(text: String): JsonObject? =
        runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()

    private fun parseTimestamp(element: JsonElement?): Long {
        val primitive = element as? JsonPrimitive ?: return 0L
        return if (primitive.isString) {
            DateParsing.parseMillis(primitive.contentOrNull) ?: 0L
        } else {
            val num = primitive.contentOrNull?.toLongOrNull() ?: return 0L
            if (num in 1L until 10_000_000_000L) num * 1_000L else num
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.intVal(key: String): Int? = (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun JsonObject.longVal(key: String): Long? = (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

    private const val STAMP_SCAN_CHARS = 1024
}
