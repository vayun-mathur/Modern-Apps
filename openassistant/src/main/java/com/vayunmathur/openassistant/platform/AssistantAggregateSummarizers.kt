package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.appstore.AppHitData
import com.vayunmathur.library.intents.appstore.AppStoreSearchQuery
import com.vayunmathur.library.intents.appstore.AppUpdatesData
import com.vayunmathur.library.intents.astronomy.AstronomyTonightData
import com.vayunmathur.library.intents.astronomy.MAX_TONIGHT_SUMMARY_CHARS
import com.vayunmathur.library.intents.education.EducationProgressData
import com.vayunmathur.library.intents.health.HealthMetricSummaryData
import com.vayunmathur.library.intents.news.NewsArticleExcerptData
import com.vayunmathur.library.intents.news.NewsHeadlineData
import com.vayunmathur.library.intents.news.NewsStoryData
import com.vayunmathur.library.intents.screentime.ScreentimeUsageData
import com.vayunmathur.library.intents.screentime.ScreentimeUsageQuery
import com.vayunmathur.library.intents.weather.WeatherForecastData
import com.vayunmathur.library.intents.travel.TripSummaryData
import com.vayunmathur.library.intents.translate.TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED
import com.vayunmathur.library.intents.translate.TRANSLATE_MAX_OUTPUT_CHARS
import com.vayunmathur.library.intents.translate.TranslateResultData
import com.vayunmathur.library.intents.photos.PHOTOS_MAX_LIMIT
import com.vayunmathur.library.intents.photos.PhotoSearchResult
import com.vayunmathur.library.intents.youpipe.VideoHitData
import com.vayunmathur.library.intents.files.FileHitData
import com.vayunmathur.library.intents.music.NowPlayingData
import com.vayunmathur.library.intents.music.PlaylistSummaryData
import com.vayunmathur.library.intents.music.PlaylistTracksData
import com.vayunmathur.library.intents.games.AchievementSummaryData

private const val HEALTH_SUMMARY_CHARS = 300

fun formatHealthValue(value: Double): String =
    if (value == value.toLong().toDouble()) {
        value.toLong().toString()
    } else {
        "%.2f".format(value).trimEnd('0').trimEnd('.')
    }

/**
 * One-line aggregate health summary for the model. The DTO already carries
 * aggregates only; this renders them (latest, average, min/max, total,
 * counts) in a few hundred characters and never any record-level data.
 */

fun summarizeHealthMetric(summary: HealthMetricSummaryData): String {
    if (summary.error != null) return "Error: health summary unavailable (${summary.error})".take(HEALTH_SUMMARY_CHARS)
    val rangeLabel = when (summary.range) {
        "today" -> "today"
        "7d" -> "last 7 days"
        "30d" -> "last 30 days"
        else -> summary.range
    }
    if (summary.recordCount == 0) return "No ${summary.metric} data in the $rangeLabel."
    val parts = mutableListOf<String>()
    summary.latestValue?.let { parts += "latest ${formatHealthValue(it)} ${summary.unit}".trim() }
    summary.average?.let {
        val label = if (summary.cumulative) "avg/day" else "avg"
        parts += "$label ${formatHealthValue(it)} ${summary.unit}".trim()
    }
    val min = summary.min
    val max = summary.max
    if (min != null && max != null) {
        parts += "range ${formatHealthValue(min)}-${formatHealthValue(max)} ${summary.unit}".trim()
    }
    summary.total?.let { parts += "total ${formatHealthValue(it)} ${summary.unit}".trim() }
    parts += "${summary.recordCount} records over ${summary.daysWithData} day(s)"
    return "${summary.metric} ($rangeLabel): ${parts.joinToString("; ")}".take(HEALTH_SUMMARY_CHARS)
}

/** One-day screen-time summary for the model: total plus top apps. */

fun summarizeScreentimeUsage(data: ScreentimeUsageData): String {
    if (!data.hasUsageAccess || data.error != null) {
        return "Screen time unavailable: usage access is not granted in Screentime"
    }
    if (data.apps.isEmpty()) return "No screen time recorded today (0m total)"
    val lines = data.apps.take(ScreentimeUsageQuery.MAX_TOP_APPS)
        .joinToString("\n") { app ->
            "${app.label.take(ScreentimeUsageQuery.MAX_LABEL_CHARS)} " +
                "(${app.packageName}): ${formatUsageDuration(app.totalMillis)}"
        }
    return "Today: ${formatUsageDuration(data.totalMillis)} total\n$lines"
}

fun formatUsageDuration(millis: Long): String {
    val totalSeconds = millis / 1_000
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m"
        else -> "${seconds}s"
    }
}

fun summarizeEducationProgress(data: EducationProgressData): String {
    val header = buildString {
        data.learnerFirstName?.let { append("$it: ") }
        append("streak ${data.streakDays}d, ${data.totalStars} stars, ")
        append("${data.skillsMastered}/${data.totalSkills} skills mastered, ")
        append("${data.skillsStarted} started")
        data.band?.let { append(" (band $it)") }
    }
    val courses = data.courses.joinToString("\n") { c ->
        "course ${c.title.take(120)} [${c.subject}]: " +
            "${c.masteredSkills}/${c.totalSkills} mastered (${c.completionPercent}%), ${c.startedSkills} started"
    }
    val subjects = data.subjects.joinToString("\n") { s ->
        "subject ${s.subject}: ${s.masteredSkills}/${s.totalSkills} mastered (${s.completionPercent}%), ${s.startedSkills} started"
    }
    val deadlines = data.upcomingDeadlines.take(5).joinToString("\n") { d ->
        "deadline ${d.title.take(120)} [${d.moduleType}] dueEpochDay=${d.dueEpochDay}"
    }
    return listOf(header, courses, subjects, deadlines).filter { it.isNotBlank() }.joinToString("\n")
}

fun summarizeNewsHeadlines(list: List<NewsHeadlineData>): String =
    if (list.isEmpty()) {
        "No headlines found"
    } else {
        list.take(10).joinToString("\n") { h ->
            "story_id=${h.storyId} url=${h.url} [${h.sourceCount} source(s)] " +
                h.title.take(160) + (h.oneLiner?.take(200)?.let { " — $it" } ?: "")
        }
    }

fun summarizeNewsStory(data: NewsStoryData): String {
    if (data.members.isEmpty()) return "No story found for story_id=${data.storyId}"
    val header = "Story ${data.title.take(160)}" +
        (data.oneLiner?.take(300)?.let { "\n$it" } ?: "")
    val lines = data.members.take(8).joinToString("\n") { m ->
        "url=${m.url} [${m.sourceName}] ${m.title.take(160)}"
    }
    return "$header\n$lines"
}

fun summarizeNewsArticle(data: NewsArticleExcerptData): String {
    if (data.excerpt.isEmpty() && data.title.isEmpty()) return "Article unavailable"
    val byline = data.byline?.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: ""
    val more = data.nextOffset?.let { "\n(next page: news_read_article offset=$it)" } ?: ""
    return "${data.title.take(160)}$byline\n${data.excerpt.take(3_000)}$more"
}

fun summarizeAstronomyTonight(result: AstronomyTonightData): String =
    when {
        result.error != null -> "Error: ${result.error}"
        result.summary.isBlank() -> "No astronomy summary available"
        else -> result.summary.take(MAX_TONIGHT_SUMMARY_CHARS)
    }

private const val FORECAST_ERROR_CHARS = 200
private const val FORECAST_LOCATION_CHARS = 80
private const val FORECAST_CONDITION_CHARS = 60
private const val FORECAST_DAYS_SHOWN = 5
private const val FORECAST_HOURS_SHOWN = 8

fun summarizeWeatherForecast(result: WeatherForecastData): String {
    result.error?.let { return it.take(FORECAST_ERROR_CHARS) }
    if (result.days.isEmpty() && result.hours.isEmpty()) return "No forecast available"
    val lines = mutableListOf<String>()
    result.locationName?.takeIf { it.isNotBlank() }?.let {
        lines += "Forecast for ${it.take(FORECAST_LOCATION_CHARS)}:"
    }
    result.days.take(FORECAST_DAYS_SHOWN).forEach { day ->
        lines += "${day.date}: ${day.condition.take(FORECAST_CONDITION_CHARS)} " +
            "${kotlin.math.round(day.lowC).toInt()}–${kotlin.math.round(day.highC).toInt()}°C, " +
            "precip ${day.precipChancePercent.coerceIn(0, 100)}%"
    }
    result.hours.take(FORECAST_HOURS_SHOWN).forEach { hour ->
        val clock = hour.time.substringAfter('T', hour.time).take(5)
        lines += "$clock: ${kotlin.math.round(hour.temperatureC).toInt()}°C " +
            "${hour.condition.take(FORECAST_CONDITION_CHARS)}, " +
            "precip ${hour.precipChancePercent.coerceIn(0, 100)}%"
    }
    return lines.joinToString("\n")
}

private const val APPSTORE_SUMMARY_CHARS = 120
private const val APPSTORE_MAX_HITS = 10
private const val APPSTORE_MAX_UPDATE_NAMES = 10

fun summarizeAppStoreApps(list: List<AppHitData>): String =
    if (list.isEmpty()) {
        "No apps found"
    } else {
        list.take(APPSTORE_MAX_HITS).joinToString("\n") { hit ->
            "${hit.name}: ${hit.summary.take(APPSTORE_SUMMARY_CHARS)}"
        }
    }

fun summarizeAppStoreUpdates(updates: AppUpdatesData): String =
    if (updates.count <= 0 || updates.names.isEmpty()) {
        "No app updates available"
    } else {
        val names = updates.names.take(APPSTORE_MAX_UPDATE_NAMES).joinToString(", ")
        "${updates.count} app update(s) available: $names"
    }

fun summarizeTripSummaries(list: List<TripSummaryData>, cap: Int = 10): String =
    if (list.isEmpty()) {
        "No trips found"
    } else {
        list.take(cap).joinToString("\n") { t ->
            "trip_id=${t.id} ${t.name} type=${t.type} status=${t.status} " +
                "startMillis=${t.startMillis} destinations=${t.destinationCount}"
        }
    }

fun summarizeTranslateResult(result: TranslateResultData): String =
    when {
        result.error == TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED ->
            "Error: translation model not downloaded; open the Translate app to download it first"
        result.error != null -> "Error: translation failed (${result.error})"
        else -> buildString {
            append(result.translatedText.take(TRANSLATE_MAX_OUTPUT_CHARS))
            if (result.inputTruncated) {
                append(" (note: input was truncated to 1,000 chars; only the first part was translated)")
            }
            if (result.outputTruncated ||
                result.translatedText.length > TRANSLATE_MAX_OUTPUT_CHARS
            ) {
                append(" (note: output was truncated to 2,000 chars)")
            }
            result.detectedLang?.takeIf { it.isNotBlank() }?.let { append(" (detected source: $it)") }
        }
    }

fun summarizePhotoSearch(result: PhotoSearchResult): String {
    if (result.totalCount == 0 || result.photos.isEmpty()) return "No photos found"
    val shown = result.photos.take(PHOTOS_MAX_LIMIT)
    val lines = shown.joinToString("\n") { p ->
        "id=${p.id} ${p.fileName.take(120)} taken=${p.takenMillis} ${p.width}x${p.height}" +
            (p.album?.let { " album=$it" } ?: "") +
            (p.mimeType?.let { " type=$it" } ?: "")
    }
    return "Found ${result.totalCount} photo(s), showing ${shown.size}:\n$lines"
}

fun summarizeYouPipeLatest(list: List<VideoHitData>, cap: Int = 10): String =
    if (list.isEmpty()) {
        "No recent subscription videos"
    } else {
        list.take(cap).joinToString("\n") { v ->
            val duration = v.durationSec?.let { " ${it}s" } ?: ""
            "video_id=${v.videoId} ${v.title.take(120)} — ${v.channelName.take(80)}" +
                " (published ${v.publishedAtMillis})$duration"
        }
    }
private const val FILE_NAME_CHARS = 120
private const val FILE_LABEL_CHARS = 60
private const val MAX_FILE_HITS_SHOWN = 10

fun summarizeFileHits(list: List<FileHitData>): String =
    if (list.isEmpty()) {
        "No files found"
    } else {
        list.take(MAX_FILE_HITS_SHOWN).joinToString("\n") { hit ->
            val where = hit.directoryLabel.take(FILE_LABEL_CHARS)
                .takeIf { it.isNotBlank() }?.let { " in $it" } ?: ""
            val kind = if (hit.isDirectory) " folder" else ""
            val size = hit.sizeBytes?.let { " ${it}B" } ?: ""
            "${hit.name.take(FILE_NAME_CHARS)}$where$kind$size modified=${hit.modifiedMillis}"
        }
    }

fun summarizePlaylistTracks(data: PlaylistTracksData): String {
    if (data.playlistName.isBlank()) return "Playlist not found"
    if (data.titles.isEmpty()) return "No tracks in '${data.playlistName}' (${data.trackCount} total)"
    val shown = data.titles.joinToString("\n") { "- $it" }
    return "Playlist '${data.playlistName}' (${data.trackCount} tracks):\n$shown"
}

fun summarizePlaylists(list: List<PlaylistSummaryData>): String =
    if (list.isEmpty()) {
        "No playlists found"
    } else {
        list.joinToString("\n") { p -> "playlist_id=${p.id} ${p.name} (${p.trackCount} tracks)" }
    }

fun summarizeNowPlaying(data: NowPlayingData): String {
    val title = data.title
    if (title.isNullOrBlank()) return "Nothing is playing"
    val state = if (data.isPlaying) "playing" else "paused"
    val who = listOfNotNull(data.artist, data.album).joinToString(" · ")
    val pos = data.positionSec
    val dur = data.durationSec
    val progress = if (pos != null && dur != null && dur > 0) " ${pos}s/${dur}s" else ""
    return "Now $state: $title${if (who.isBlank()) "" else " — $who"}$progress"
}

fun summarizeAchievementSummary(data: AchievementSummaryData): String {
    val head = "Level ${data.level} (${data.title}) · ${data.xp} XP " +
        "(${data.xpToNextLevel} to next) · streak ${data.streakDays}d " +
        "(best ${data.longestStreakDays}d) · achievements ${data.unlockedCount}/${data.totalCount}"
    if (data.recent.isEmpty()) return head
    val recent = data.recent.joinToString("\n") { "- ${it.game}: ${it.achievement}" }
    return "$head\nRecent:\n$recent"
}
