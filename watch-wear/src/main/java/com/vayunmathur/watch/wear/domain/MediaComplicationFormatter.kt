package com.vayunmathur.watch.wear.domain

import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot

/**
 * Deduplication key covering only the fields displayed by the Now Playing
 * watch-face complication and the OngoingActivity / ongoing notification.
 * Excludes playback position, volume, and generation ticks so periodic
 * progress updates do not spam complication update requests or restart the
 * OngoingActivity equalizer animation.
 */
data class MediaSurfaceKey(
    val activeSessionId: String,
    val title: String,
    val artist: String,
    val appLabel: String,
    val isPlaying: Boolean,
)

/** Pure formatted data rendered by `MediaComplicationService`. */
data class MediaComplicationModel(
    val hasActiveSession: Boolean,
    val isPlaying: Boolean,
    val shortText: String,
    val shortTitle: String?,
    val longText: String,
    val longTitle: String?,
    val accessibilityTrackLabel: String,
)

/** Extracts the deduplication key for [MediaControlsState.active], or null when no session exists. */
fun MediaControlsState.toMediaSurfaceKey(): MediaSurfaceKey? =
    active?.let { session ->
        MediaSurfaceKey(
            activeSessionId = session.id,
            title = session.title,
            artist = session.artist,
            appLabel = session.appLabel,
            isPlaying = session.isPlaying,
        )
    }

/** Formats [state] into complication display text for active and idle states. */
fun formatMediaComplication(
    state: MediaControlsState,
    notPlayingLabel: String,
    idleShortLabel: String,
    fallbackTitle: String,
): MediaComplicationModel {
    val session = state.active
    if (session == null) {
        return MediaComplicationModel(
            hasActiveSession = false,
            isPlaying = false,
            shortText = idleShortLabel,
            shortTitle = null,
            longText = notPlayingLabel,
            longTitle = null,
            accessibilityTrackLabel = notPlayingLabel,
        )
    }
    return formatActiveSessionComplication(session, fallbackTitle)
}

private fun formatActiveSessionComplication(
    session: MediaSessionSnapshot,
    fallbackTitle: String,
): MediaComplicationModel {
    val primary =
        session.title
            .trim()
            .ifBlank { session.appLabel.trim() }
            .ifBlank { fallbackTitle }
    val artist = session.artist.trim()
    val app = session.appLabel.trim()
    val secondaryParts =
        listOfNotNull(
            artist.takeIf { it.isNotEmpty() },
            app.takeIf { it.isNotEmpty() && session.title.isNotBlank() },
        )
    val longSubtitle = secondaryParts.joinToString(" • ").ifEmpty { null }
    val shortSubtitle =
        artist.ifEmpty {
            app.takeIf { it.isNotEmpty() && session.title.isNotBlank() }
        }
    val accessible =
        if (longSubtitle != null) {
            "$primary, $longSubtitle"
        } else {
            primary
        }
    return MediaComplicationModel(
        hasActiveSession = true,
        isPlaying = session.isPlaying,
        shortText = primary,
        shortTitle = shortSubtitle,
        longText = primary,
        longTitle = longSubtitle,
        accessibilityTrackLabel = accessible,
    )
}
