package com.vayunmathur.uniflix.ui

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.vayunmathur.uniflix.domain.DrmInfo
import com.vayunmathur.uniflix.domain.SubtitleTrack

/**
 * Headers for a Widevine licence request: the stream's own session headers
 * (e.g. a provider Bearer token) with the licence-specific headers on top.
 * Providers split auth between the two maps inconsistently (Max puts its
 * Bearer only on the media request, Paramount on both, Disney only on the
 * licence), and Media3's licence callback otherwise inherits none of the
 * media request's headers, so both maps must reach the licence server.
 * Licence headers win on a case-insensitive name clash.
 */
internal fun licenseRequestHeaders(
    drm: DrmInfo?,
    mediaHeaders: Map<String, String>,
): Map<String, String> {
    if (drm == null) return emptyMap()
    val merged = linkedMapOf<String, String>()
    for ((name, value) in mediaHeaders) {
        if (name.isNotBlank() && value.isNotBlank()) merged[name.trim()] = value
    }
    for ((name, value) in drm.headers) {
        if (name.isBlank() || value.isBlank()) continue
        val key = name.trim()
        merged.keys.firstOrNull { it.equals(key, ignoreCase = true) }?.let { merged.remove(it) }
        merged[key] = value
    }
    return merged
}

/**
 * Media3 DRM configuration for [drm], or null when the stream is clear or
 * the scheme is unsupported (only Widevine is playable). The licence request
 * still goes to the provider's licence server; nothing is decrypted here.
 */
@OptIn(UnstableApi::class)
internal fun drmConfiguration(
    drm: DrmInfo?,
    mediaHeaders: Map<String, String> = emptyMap(),
): MediaItem.DrmConfiguration? {
    if (drm == null) return null
    val licenseUrl = drm.licenseUrl.trim()
    if (licenseUrl.isBlank()) return null
    if (!drm.scheme.trim().equals("widevine", ignoreCase = true)) return null
    return MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID)
        .setLicenseUri(licenseUrl)
        .setLicenseRequestHeaders(licenseRequestHeaders(drm, mediaHeaders))
        .setMultiSession(true)
        .build()
}

/**
 * Explicit adaptive-stream MIME type for [url], or null to let Media3 infer
 * it. Inference keys off the URL path suffix, which signed CDN URLs do not
 * always carry (extensionless manifest paths), so a recognised suffix is
 * pinned explicitly; anything else is left to Media3 rather than guessed.
 */
internal fun streamMimeType(url: String): String? {
    val path = url.substringBefore('?').substringBefore('#').trim().lowercase()
        .trimEnd('/')
    return when {
        path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
        path.endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
        path.endsWith(".ism") || path.endsWith(".ism/manifest") -> MimeTypes.APPLICATION_SS
        else -> null
    }
}

/**
 * One text track embedded in the stream manifest itself (e.g. a DASH
 * in-manifest caption track), as opposed to a sidecar [SubtitleTrack] fetched
 * from its own URL. [groupIndex]/[trackIndex] locate the track inside the
 * player's current [Tracks] so a picker choice can become an exact
 * [TrackSelectionOverride]; [id] is the stable picker identity.
 */
internal data class EmbeddedTextTrack(
    val id: String,
    val displayName: String,
    val language: String,
    val label: String,
    val groupIndex: Int,
    val trackIndex: Int,
)

/** Picker label for an embedded track: its manifest label, language, or both. */
internal fun embeddedTextTrackDisplayName(label: String?, language: String?, ordinal: Int): String {
    val cleanLabel = label?.trim()?.takeIf { it.isNotEmpty() }
    val cleanLanguage = language?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        cleanLabel != null && cleanLanguage != null && !cleanLabel.equals(cleanLanguage, ignoreCase = true) ->
            "$cleanLabel ($cleanLanguage)"
        cleanLabel != null -> cleanLabel
        cleanLanguage != null -> cleanLanguage
        else -> "Caption $ordinal"
    }
}

/** Embedded text tracks in [tracks], in manifest order; non-text groups are ignored. */
@OptIn(UnstableApi::class)
internal fun embeddedTextTracks(tracks: Tracks): List<EmbeddedTextTrack> {
    val result = mutableListOf<EmbeddedTextTrack>()
    tracks.groups.forEachIndexed { groupIndex, group ->
        if (group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
        for (trackIndex in 0 until group.length) {
            val format = group.getTrackFormat(trackIndex)
            val label = format.label ?: format.labels.firstOrNull()?.value
            result += EmbeddedTextTrack(
                id = "$groupIndex:$trackIndex:${format.id.orEmpty()}",
                displayName = embeddedTextTrackDisplayName(label, format.language, result.size + 1),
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
 * Applies the viewer's subtitle choice to a track-selection builder.
 *
 * Sidecars win: a selected [selectedSubtitle] enables text and prefers its
 * language, exactly as before, and with sidecars present but none selected
 * the text type is disabled (Off). With no sidecars, the text type is never
 * disabled — embedded manifest tracks must stay selectable — so Off is
 * expressed with `selectTextByDefault = false` and no override/preference
 * (nothing is auto-enabled), while a chosen embedded track is applied as an
 * exact [embeddedOverride] when its group is known, else by language.
 */
internal fun TrackSelectionParameters.Builder.applySubtitleSelection(
    hasSidecarSubtitles: Boolean,
    selectedSubtitle: SubtitleTrack?,
    selectedEmbedded: EmbeddedTextTrack?,
    embeddedOverride: TrackSelectionOverride? = null,
): TrackSelectionParameters.Builder = apply {
    clearOverridesOfType(C.TRACK_TYPE_TEXT)
    when {
        selectedSubtitle != null -> {
            setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            setSelectTextByDefault(true)
            setPreferredTextLanguage(selectedSubtitle.language)
        }
        selectedEmbedded != null -> {
            setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            setSelectTextByDefault(true)
            if (embeddedOverride != null) {
                addOverride(embeddedOverride)
            }
            if (selectedEmbedded.language.isNotBlank()) {
                setPreferredTextLanguage(selectedEmbedded.language)
            } else {
                setPreferredTextLanguages()
            }
        }
        hasSidecarSubtitles -> setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        else -> {
            setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            setSelectTextByDefault(false)
            setPreferredTextLanguages()
        }
    }
}

/** What to do with the resume position when the player is released. */
internal enum class ResumeDecision { Save, Clear, Skip }

/** Fraction of the duration past which a title counts as finished. */
private const val FINISHED_FRACTION = 0.95

/**
 * Resume decision at player release. A position is only saved once playback
 * actually started (first frame rendered, no pre-playback error, position
 * past zero) — backing out after a licence error must not overwrite a good
 * saved position with 0. A finished title (ended, or past 95%) clears the
 * saved position instead, so it restarts from the beginning next time.
 */
internal fun resumeDecision(
    positionMs: Long,
    durationMs: Long,
    hasRenderedFirstFrame: Boolean,
    errorBeforePlaybackStarted: Boolean,
    playbackEnded: Boolean,
): ResumeDecision {
    // Guards first: a release that never really played must neither save
    // nor clear — clearing would delete a good saved position on an
    // error-before-start back-out that happens to report ended/past-95%.
    if (!hasRenderedFirstFrame || errorBeforePlaybackStarted) return ResumeDecision.Skip
    if (playbackEnded) return ResumeDecision.Clear
    if (durationMs > 0 && positionMs > 0 && positionMs >= durationMs * FINISHED_FRACTION) {
        return ResumeDecision.Clear
    }
    if (positionMs <= 0L) return ResumeDecision.Skip
    return ResumeDecision.Save
}

/** Best-effort MIME for a sidecar track from its URL; ExoPlayer sniffs the rest. */
internal fun subtitleMime(url: String): String {
    val lower = url.substringBefore('?').lowercase()
    return when {
        lower.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
        lower.endsWith(".ttml") || lower.endsWith(".dfxp") -> MimeTypes.APPLICATION_TTML
        else -> MimeTypes.TEXT_VTT
    }
}

