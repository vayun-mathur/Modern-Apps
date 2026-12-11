package com.vayunmathur.youpipe.intents

import android.content.Intent
import com.vayunmathur.youpipe.network.parseSharedVideoId

/**
 * Validated launch contract for [com.vayunmathur.youpipe.MainActivity] and its
 * exported share aliases (`.ShareWatchLater`, `.SharePlaylist`).
 *
 * Every exported entry point validates scheme, host, MIME type, and payload
 * bounds here before the Activity routes on the result.
 */
sealed interface YouPipeLaunchIntent {
    /** Launches directly into the Settings tab (`ACTION_APPLICATION_PREFERENCES`). */
    data object OpenSettings : YouPipeLaunchIntent

    /** Launches into the video player for [videoId]. */
    data class OpenVideo(val videoId: Long) : YouPipeLaunchIntent

    /** Launches into the video player and queues adding [videoId] to Watch later. */
    data class AddToWatchLater(val videoId: Long) : YouPipeLaunchIntent

    /** Launches into the video player and opens the playlist picker for [videoId]. */
    data class AddToPlaylist(val videoId: Long) : YouPipeLaunchIntent

    /** Falls back to the user's configured default launch page. */
    data object Default : YouPipeLaunchIntent

    /** Shared constants and parser for [YouPipeLaunchIntent]. */
    companion object {
        private const val MAX_SHARED_TEXT_CHARS = 4_096

        private val ALLOWED_SCHEMES = setOf("http", "https")

        private val ALLOWED_HOSTS = setOf(
            "youtube.com",
            "www.youtube.com",
            "m.youtube.com",
            "youtu.be",
        )

        /** Parses and validates an incoming Activity [intent] into a typed launch target. */
        fun fromIntent(intent: Intent, packageName: String): YouPipeLaunchIntent {
            if (intent.action == Intent.ACTION_APPLICATION_PREFERENCES) {
                return OpenSettings
            }
            if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.take(MAX_SHARED_TEXT_CHARS)
                val videoId = sharedText?.let { parseSharedVideoId(it) }
                if (videoId != null) {
                    return when (intent.component?.className) {
                        "$packageName.ShareWatchLater" -> AddToWatchLater(videoId)
                        "$packageName.SharePlaylist" -> AddToPlaylist(videoId)
                        else -> OpenVideo(videoId)
                    }
                }
            }
            val uri = intent.data
            if (uri != null) {
                val scheme = uri.scheme?.lowercase()
                val host = uri.host?.lowercase()
                if (scheme in ALLOWED_SCHEMES && host in ALLOWED_HOSTS) {
                    parseSharedVideoId(uri.toString().take(MAX_SHARED_TEXT_CHARS))?.let { videoId ->
                        return OpenVideo(videoId)
                    }
                }
            }
            return Default
        }
    }
}
