package com.vayunmathur.podcasts

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the Podcasts and Audiobooks app. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination held until initial Room emissions land. */
    @Serializable
    data object Loading : Route

    /** Latest episodes inbox tab. */
    @Serializable
    data object Latest : Route

    /** Subscribed shows and first-party Discover catalog tab. */
    @Serializable
    data object Shows : Route

    /** Up Next playback queue tab. */
    @Serializable
    data object Queue : Route

    /** Local audiobooks library tab. */
    @Serializable
    data object Audiobooks : Route

    /** Offline episode downloads management screen. */
    @Serializable
    data object Downloads : Route

    /** Podcast show detail and episode list screen. */
    @Serializable
    data class ShowDetail(
        val showId: String,
    ) : Route

    /** Podcast episode detail and show notes screen. */
    @Serializable
    data class EpisodeDetail(
        val episodeId: String,
    ) : Route

    /** Local audiobook detail, chapters, speed, and bookmarks screen. */
    @Serializable
    data class AudiobookDetail(
        val bookId: String,
    ) : Route

    /** Full Now Playing screen with scrubber, speed, sleep timer, chapters, and bookmarks. */
    @Serializable
    data object NowPlaying : Route

    /** Playback, downloads, and OPML settings screen. */
    @Serializable
    data object Settings : Route

    /** Dialog for entering an explicit private RSS/Atom feed URL. */
    @Serializable
    data object SubscribeRssDialog : Route

    /** Dialog for choosing pitch-corrected playback speed (`0.5×`–`3.0×`). */
    @Serializable
    data object PlaybackSpeedDialog : Route

    /** Dialog for configuring the sleep timer. */
    @Serializable
    data object SleepTimerDialog : Route

    /** Dialog listing chapters for [mediaId] to jump directly to a chapter start. */
    @Serializable
    data class ChaptersDialog(
        val mediaId: String,
        val isAudiobook: Boolean,
    ) : Route

    /** Dialog listing timestamped bookmarks for [mediaId]. */
    @Serializable
    data class BookmarksDialog(
        val mediaId: String,
        val isAudiobook: Boolean,
    ) : Route

    /** Dialog for saving a new bookmark note at [positionMs] on [mediaId]. */
    @Serializable
    data class AddBookmarkDialog(
        val mediaId: String,
        val isAudiobook: Boolean,
        val positionMs: Long,
    ) : Route
}
