package com.vayunmathur.podcasts.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Manifest describing the downloadable first-party offline SQLite + FTS5 podcast search index. */
@Serializable
data class SearchArchiveManifest(
    val version: String,
    val url: String,
    val sha256: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("feed_count") val feedCount: Long,
)

/** One podcast feed entry read from the downloaded offline SQLite + FTS5 search index. */
data class OfflineFeedEntry(
    val id: Long,
    val rank: Int,
    val title: String,
    val author: String,
    val description: String,
    val rssUrl: String,
    val artworkUrl: String?,
    val language: String?,
    val categories: String,
    val episodeCount: Int,
    val newestPubMillis: Long,
    val popularity: Int,
)

/** One chapter marker within a podcast episode or local audiobook. */
@Serializable
data class ChapterMark(
    val title: String,
    val startMs: Long,
    val endMs: Long? = null,
    val url: String? = null,
    val imageUrl: String? = null,
)

/** Parsed episode metadata from an RSS/Atom feed or first-party server feed snapshot. */
data class ParsedEpisode(
    val guid: String,
    val title: String,
    val description: String,
    val audioUrl: String,
    val audioMimeType: String = "audio/mpeg",
    val fileSizeBytes: Long = 0L,
    val artworkUrl: String? = null,
    val publishedAtMillis: Long = 0L,
    val durationMs: Long = 0L,
    val episodeNumber: Int? = null,
    val seasonNumber: Int? = null,
    val chaptersUrl: String? = null,
    val chapters: List<ChapterMark> = emptyList(),
)

/** Parsed podcast show and its episodes from an RSS/Atom feed. */
data class ParsedPodcastFeed(
    val title: String,
    val author: String,
    val description: String,
    val artworkUrl: String?,
    val language: String?,
    val categories: List<String>,
    val episodes: List<ParsedEpisode>,
)

/** One category published in `https://static.maproj.org/podcasts/v1/catalog.json` or `categories.json`. */
data class CatalogCategory(
    val id: String,
    val name: String,
    val showCount: Int = 0,
)

/** One show entry from the first-party catalog at `https://static.maproj.org/podcasts/v1/catalog.json`. */
data class CatalogShow(
    val id: String,
    val title: String,
    val author: String,
    val description: String,
    val artworkUrl: String?,
    val categories: List<String>,
    val language: String?,
    val feedJsonUrl: String,
    val latestEpisodeAtMillis: Long = 0L,
    val episodeCount: Int = 0,
)

/** Parsed first-party podcast catalog snapshot. */
data class ServerCatalog(
    val generatedAt: String?,
    val categories: List<CatalogCategory>,
    val shows: List<CatalogShow>,
)

/** Parsed first-party per-show feed JSON from `https://static.maproj.org/podcasts/v1/feeds/{id}.json`. */
data class ServerFeedSnapshot(
    val generatedAt: String?,
    val show: CatalogShow,
    val episodes: List<ParsedEpisode>,
)

/** One feed entry parsed from or exported to an OPML document. */
data class OpmlFeed(
    val title: String,
    val xmlUrl: String,
    val htmlUrl: String? = null,
    val category: String? = null,
)

/** Sleep timer configuration for playback. */
sealed interface SleepTimerMode {
    /** Sleep timer disabled. */
    data object Off : SleepTimerMode

    /** Pause playback after [minutes] minutes. */
    data class Minutes(
        val minutes: Int,
    ) : SleepTimerMode

    /** Pause playback when the current episode or chapter finishes. */
    data object EndOfEpisode : SleepTimerMode
}

/** Live sleep timer state tracked during playback. */
data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.Off,
    val remainingMs: Long = 0L,
) {
    val isActive: Boolean
        get() = mode != SleepTimerMode.Off && (mode == SleepTimerMode.EndOfEpisode || remainingMs > 0L)
}

/** Unified playback descriptor for either a podcast episode or a local audiobook. */
data class PlayableItem(
    val id: String,
    val isAudiobook: Boolean,
    val title: String,
    val subtitle: String,
    val mediaUri: String,
    val artworkUri: String?,
    val durationMs: Long,
    val resumePositionMs: Long,
    val playbackSpeed: Float,
    val chapters: List<ChapterMark> = emptyList(),
)

/** Episode filter chip options on the Latest inbox screen. */
enum class LatestFilter {
    ALL,
    UNPLAYED,
    DOWNLOADED,
}
