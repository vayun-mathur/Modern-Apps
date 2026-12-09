package com.vayunmathur.uniflix.ui

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.vayunmathur.uniflix.domain.SubtitleTrack

/**
 * One audio track in the stream, as offered by the audio picker.
 * [groupIndex]/[trackIndex] locate it in the player's current [Tracks] so a
 * choice can become an exact [TrackSelectionOverride]; [id] is picker identity.
 */
internal data class AudioTrackOption(
    val id: String,
    val displayName: String,
    val language: String,
    val label: String,
    val groupIndex: Int,
    val trackIndex: Int,
)

/** Picker label for an audio track: its manifest label, language, or both. */
internal fun audioTrackDisplayName(label: String?, language: String?, ordinal: Int): String =
    embeddedTextTrackDisplayName(label, language, ordinal).replaceFirst("Caption", "Audio")

/** Audio tracks in [tracks], in manifest order; non-audio groups are ignored. */
@OptIn(UnstableApi::class)
internal fun audioTracks(tracks: Tracks): List<AudioTrackOption> {
    val result = mutableListOf<AudioTrackOption>()
    tracks.groups.forEachIndexed { groupIndex, group ->
        if (group.type != C.TRACK_TYPE_AUDIO) return@forEachIndexed
        for (trackIndex in 0 until group.length) {
            val format = group.getTrackFormat(trackIndex)
            val label = format.label ?: format.labels.firstOrNull()?.value
            result += AudioTrackOption(
                id = "$groupIndex:$trackIndex:${format.id.orEmpty()}",
                displayName = audioTrackDisplayName(label, format.language, result.size + 1),
                language = format.language?.trim().orEmpty(),
                label = label?.trim().orEmpty(),
                groupIndex = groupIndex,
                trackIndex = trackIndex,
            )
        }
    }
    return result
}

/**
 * Applies the viewer's audio choice: no choice leaves the player's default
 * (Auto), a choice prefers its language and, when its group is known, pins
 * the exact track with [audioOverride]. Audio is never disabled.
 */
internal fun TrackSelectionParameters.Builder.applyAudioSelection(
    selectedAudio: AudioTrackOption?,
    audioOverride: TrackSelectionOverride? = null,
): TrackSelectionParameters.Builder = apply {
    clearOverridesOfType(C.TRACK_TYPE_AUDIO)
    if (selectedAudio == null) {
        setPreferredAudioLanguages()
    } else {
        if (audioOverride != null) addOverride(audioOverride)
        if (selectedAudio.language.isNotBlank()) {
            setPreferredAudioLanguage(selectedAudio.language)
        } else {
            setPreferredAudioLanguages()
        }
    }
}

/** Language-tag match on the primary subtag: `en` matches `en-US` and vice versa. */
internal fun languageMatches(preferred: String?, candidate: String?): Boolean {
    val wanted = preferred?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
    val offered = candidate?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
    return wanted.substringBefore('-') == offered.substringBefore('-')
}

/** Sidecar subtitle in [tracks] matching [language], or null (stay Off / Auto). */
internal fun subtitleTrackForLanguage(tracks: List<SubtitleTrack>, language: String?): SubtitleTrack? =
    tracks.firstOrNull { languageMatches(language, it.language) }

/** Embedded text track matching [language], or null. */
internal fun embeddedTrackForLanguage(
    tracks: List<EmbeddedTextTrack>,
    language: String?,
): EmbeddedTextTrack? = tracks.firstOrNull { languageMatches(language, it.language) }

/** Audio track matching [language], or null (stay on the player's default). */
internal fun audioTrackForLanguage(tracks: List<AudioTrackOption>, language: String?): AudioTrackOption? =
    tracks.firstOrNull { languageMatches(language, it.language) }
