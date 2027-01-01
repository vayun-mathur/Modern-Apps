package com.vayunmathur.musichoarder.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** Low-level JSON traversal helpers for YouTube Music InnerTube payloads. */
internal object YtMusicJsonExtractors {
    private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")
    private val DURATION_REGEX = Regex("""^(\d{1,2}:)?\d{1,2}:\d{2}$""")

    fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    fun JsonObject.arr(key: String): JsonArray = (this[key] as? JsonArray) ?: EMPTY_ARRAY

    fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    fun extractRunsText(node: JsonObject?): String {
        if (node == null) return ""
        node.str("simpleText")?.let { if (it.isNotBlank()) return it }
        val runs = node.arr("runs")
        if (runs.isEmpty()) return ""
        return buildString {
            for (el in runs) {
                val text = (el as? JsonObject)?.str("text") ?: continue
                append(text)
            }
        }.trim()
    }

    fun extractRunsList(node: JsonObject?): List<JsonObject> {
        if (node == null) return emptyList()
        return node.arr("runs").mapNotNull { it as? JsonObject }
    }

    fun extractBestThumbnailUrl(node: JsonObject?): String {
        if (node == null) return ""
        val thumbs =
            node.obj("musicThumbnailRenderer")?.obj("thumbnail")?.arr("thumbnails")
                ?: node.obj("thumbnail")?.arr("thumbnails")
                ?: node.arr("thumbnails")
        var bestUrl = ""
        var bestWidth = -1
        for (el in thumbs) {
            val obj = el as? JsonObject ?: continue
            val url = obj.str("url").orEmpty()
            val width = obj.int("width") ?: 0
            if (url.isNotBlank() && width >= bestWidth) {
                bestUrl = url
                bestWidth = width
            }
        }
        return bestUrl
    }

    fun parseDurationSeconds(text: String): Int {
        val trimmed = text.trim()
        if (!DURATION_REGEX.matches(trimmed)) return 0
        val parts = trimmed.split(':').mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    fun extractYear(text: String): String =
        YEAR_REGEX
            .find(text)
            ?.groupValues
            ?.get(1)
            .orEmpty()

    fun findContinuationToken(node: JsonElement?): String? {
        if (node == null) return null
        return when (node) {
            is JsonObject -> findContinuationInObject(node)
            is JsonArray -> node.firstNotNullOfOrNull { findContinuationToken(it) }
            else -> null
        }
    }

    fun collectByKey(
        node: JsonElement?,
        targetKey: String,
        out: MutableList<JsonObject>,
    ) {
        when (node) {
            is JsonObject -> {
                (node[targetKey] as? JsonObject)?.let { out.add(it) }
                for ((key, value) in node) {
                    if (key != targetKey) collectByKey(value, targetKey, out)
                }
            }
            is JsonArray -> {
                for (el in node) collectByKey(el, targetKey, out)
            }
            else -> Unit
        }
    }

    fun findFirstByKey(
        node: JsonElement?,
        targetKey: String,
    ): JsonObject? =
        when (node) {
            is JsonObject -> {
                (node[targetKey] as? JsonObject) ?: node.values.firstNotNullOfOrNull {
                    findFirstByKey(it, targetKey)
                }
            }
            is JsonArray -> node.firstNotNullOfOrNull { findFirstByKey(it, targetKey) }
            else -> null
        }

    fun extractVideoIdFromListItem(item: JsonObject): String? {
        val playlistData = item.obj("playlistItemData")?.str("videoId")
        if (!playlistData.isNullOrBlank()) return playlistData
        val overlayId =
            item
                .obj("overlay")
                ?.obj("musicItemThumbnailOverlayRenderer")
                ?.obj("content")
                ?.obj("musicPlayButtonRenderer")
                ?.obj("playNavigationEndpoint")
                ?.obj("watchEndpoint")
                ?.str("videoId")
        if (!overlayId.isNullOrBlank()) return overlayId
        val flexRuns = extractFlexColumnRuns(item, 0)
        for (run in flexRuns) {
            val id = run.obj("navigationEndpoint")?.obj("watchEndpoint")?.str("videoId")
            if (!id.isNullOrBlank()) return id
        }
        return item.obj("navigationEndpoint")?.obj("watchEndpoint")?.str("videoId")
    }

    fun extractBrowseId(item: JsonObject): String? =
        item.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")

    fun extractPlaylistId(item: JsonObject): String? {
        val overlay =
            item
                .obj("overlay")
                ?.obj("musicItemThumbnailOverlayRenderer")
                ?.obj("content")
                ?.obj("musicPlayButtonRenderer")
                ?.obj("playNavigationEndpoint")
        val watchPl = overlay?.obj("watchPlaylistEndpoint")?.str("playlistId")
        if (!watchPl.isNullOrBlank()) return watchPl
        val watchEp = overlay?.obj("watchEndpoint")?.str("playlistId")
        if (!watchEp.isNullOrBlank()) return watchEp
        return item.obj("navigationEndpoint")?.obj("watchPlaylistEndpoint")?.str("playlistId")
    }

    fun extractFlexColumnText(
        item: JsonObject,
        index: Int,
    ): String {
        val cols = item.arr("flexColumns")
        if (index >= cols.size) return ""
        val col = cols[index].jsonObject.obj("musicResponsiveListItemFlexColumnRenderer") ?: return ""
        return extractRunsText(col.obj("text"))
    }

    fun extractFlexColumnRuns(
        item: JsonObject,
        index: Int,
    ): List<JsonObject> {
        val cols = item.arr("flexColumns")
        if (index >= cols.size) return emptyList()
        val col = cols[index].jsonObject.obj("musicResponsiveListItemFlexColumnRenderer") ?: return emptyList()
        return extractRunsList(col.obj("text"))
    }

    fun extractFixedColumnText(
        item: JsonObject,
        index: Int,
    ): String {
        val cols = item.arr("fixedColumns")
        if (index >= cols.size) return ""
        val col = cols[index].jsonObject.obj("musicResponsiveListItemFixedColumnRenderer") ?: return ""
        return extractRunsText(col.obj("text"))
    }

    private fun findContinuationInObject(obj: JsonObject): String? {
        obj.obj("nextContinuationData")?.str("continuation")?.let { return it }
        obj
            .obj("continuationEndpoint")
            ?.obj("continuationCommand")
            ?.str("token")
            ?.let { return it }
        for (value in obj.values) {
            findContinuationToken(value)?.let { return it }
        }
        return null
    }

    private val EMPTY_ARRAY = JsonArray(emptyList())
}
