package com.vayunmathur.podcasts.domain

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.util.Locale

/**
 * Pure, non-throwing parser and serializer for Podcasting 2.0 JSON Chapters,
 * Podlove Simple Chapters timecodes, and persisted chapter JSON lists.
 */
object ChaptersParser {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Parses Podcasting 2.0 JSON Chapters (`application/json+chapters`):
     * `{"version":"1.2.0","chapters":[{"startTime":0,"title":"Intro","url":"...","img":"..."}]}`.
     */
    fun parseJsonChapters(raw: String): List<ChapterMark> {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val array = root["chapters"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        val parsed =
            array.mapNotNull { elem ->
                val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
                parseJsonChapterObject(obj)
            }
        return normalizeChapters(parsed)
    }

    /** Parses an `HH:MM:SS.mmm`, `MM:SS`, or raw seconds duration/timecode string to milliseconds. */
    fun parseTimecodeMs(raw: String?): Long? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = trimmed.split(':')
        return when (parts.size) {
            1 -> parseSecondsToMs(parts[0])
            2 -> parseMinSecMs(parts[0], parts[1])
            3 -> parseHourMinSecMs(parts[0], parts[1], parts[2])
            else -> null
        }
    }

    private fun parseMinSecMs(
        minRaw: String,
        secRaw: String,
    ): Long? {
        val mins = minRaw.toLongOrNull()?.takeIf { it >= 0L } ?: return null
        val secsMs = parseSecondsToMs(secRaw) ?: return null
        return mins * 60_000L + secsMs
    }

    private fun parseHourMinSecMs(
        hourRaw: String,
        minRaw: String,
        secRaw: String,
    ): Long? {
        val hours = hourRaw.toLongOrNull()?.takeIf { it >= 0L } ?: return null
        val minSec = parseMinSecMs(minRaw, secRaw) ?: return null
        return hours * 3_600_000L + minSec
    }

    /** Serializes [chapters] into compact JSON for Room storage. */
    fun encodeChapters(chapters: List<ChapterMark>): String =
        if (chapters.isEmpty()) "[]" else json.encodeToString(chapters)

    /** Decodes Room-stored chapters JSON safely without ever throwing. */
    fun decodeChapters(raw: String?): List<ChapterMark> {
        if (raw.isNullOrBlank() || raw == "[]") return emptyList()
        return runCatching { json.decodeFromString<List<ChapterMark>>(raw) }.getOrDefault(emptyList())
    }

    /** Sorts chapters by [ChapterMark.startMs] and fills missing [ChapterMark.endMs] from the next chapter. */
    fun normalizeChapters(chapters: List<ChapterMark>): List<ChapterMark> {
        if (chapters.isEmpty()) return emptyList()
        val sorted = chapters.sortedBy { it.startMs }
        return sorted.mapIndexed { idx, chapter ->
            val nextStart = sorted.getOrNull(idx + 1)?.startMs
            val end = chapter.endMs ?: nextStart
            chapter.copy(endMs = end)
        }
    }

    private fun parseJsonChapterObject(obj: JsonObject): ChapterMark? {
        val startSec =
            (obj["startTime"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
                ?: (obj["start_ms"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.let { it / 1_000.0 }
                ?: return null
        if (!startSec.isFinite() || startSec < 0.0) return null
        val title = (obj["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val resolvedTitle = title.ifEmpty { defaultChapterTitle(startSec) }
        val endSec = (obj["endTime"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
        val url = (obj["url"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(PlaybackDomain::isHttpUrl)
        val img =
            ((obj["img"] ?: obj["image"]) as? JsonPrimitive)
                ?.contentOrNull
                ?.trim()
                ?.takeIf(PlaybackDomain::isHttpUrl)
        return ChapterMark(
            title = resolvedTitle,
            startMs = (startSec * 1_000.0).toLong().coerceAtLeast(0L),
            endMs = endSec?.takeIf { it.isFinite() && it >= startSec }?.let { (it * 1_000.0).toLong() },
            url = url,
            imageUrl = img,
        )
    }

    private fun parseSecondsToMs(raw: String): Long? {
        val seconds = raw.trim().toDoubleOrNull() ?: return null
        if (!seconds.isFinite() || seconds < 0.0) return null
        return (seconds * 1_000.0).toLong()
    }

    private fun defaultChapterTitle(startSec: Double): String =
        String.format(Locale.US, "Chapter %s", PlaybackDomain.formatDuration((startSec * 1_000.0).toLong()))
}
