package com.vayunmathur.uniflix.ui

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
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

/** How deep a failure's cause chain is searched for its HTTP status / DRM cause. */
private const val CAUSE_CHAIN_DEPTH = 32

/** HTTP status buried in a playback failure's cause chain, if any. */
private fun playbackHttpStatus(error: androidx.media3.common.PlaybackException): Int? {
    var cause: Throwable? = error
    repeat(CAUSE_CHAIN_DEPTH) {
        val current = cause ?: return null
        if (current is HttpDataSource.InvalidResponseCodeException) return current.responseCode
        cause = current.cause
    }
    return null
}

/**
 * One classified playback failure: the Media3 error code, any buried HTTP
 * status, whether the licence path failed, and the viewer-facing text.
 */
internal data class PlaybackFailure(
    val errorCode: Int,
    val httpStatus: Int?,
    val isDrm: Boolean,
    val text: String,
) {
    /** Licence/HTTP-class failures are the ones another provider can plausibly fix. */
    val providerFallbackEligible: Boolean get() = isProviderFallbackEligible(errorCode, httpStatus, isDrm)
}

/** Whether a failure class is worth one automatic resolve from another provider. */
internal fun isProviderFallbackEligible(errorCode: Int, httpStatus: Int?, isDrm: Boolean): Boolean =
    isDrm || httpStatus != null

/** Classifies [error] once so the player, fallback and error panel agree. */
internal fun playbackFailure(error: androidx.media3.common.PlaybackException): PlaybackFailure {
    val httpStatus = playbackHttpStatus(error)
    val isDrm = error.errorCode in 6000..6999 ||
        generateSequence<Throwable>(error) { it.cause }.take(CAUSE_CHAIN_DEPTH)
            .any { it.javaClass.name.contains("Drm") || it.javaClass.name.contains("MediaDrm") }
    return PlaybackFailure(
        errorCode = error.errorCode,
        httpStatus = httpStatus,
        isDrm = isDrm,
        text = playbackErrorText(error.errorCode, httpStatus, isDrm),
    )
}

/**
 * Actionable player-error text for [error]. Media3's own messages (and the
 * generic friendly mapping, which cannot see an HTTP status on a
 * `InvalidResponseCodeException`) leave a licence 401 or a manifest 403 as
 * unexplained noise, so the status and the DRM/media distinction are mapped
 * here instead. No exception text is echoed.
 */
internal fun playbackErrorText(error: androidx.media3.common.PlaybackException): String =
    playbackFailure(error).text

/** Maps a classified playback failure (Media3 error code + buried HTTP status) to text. */
internal fun playbackErrorText(errorCode: Int, httpStatus: Int?, isDrm: Boolean): String {
    if (isDrm) return drmPlaybackErrorText(errorCode, httpStatus)
    return when {
        httpStatus == 401 || httpStatus == 403 ->
            "This provider rejected the stream (HTTP $httpStatus). " +
                "Your sign-in may have expired \u2014 sign in again from Addons, then retry."
        httpStatus == 400 ->
            "This provider rejected the stream request (HTTP 400). Try another server."
        httpStatus == 402 ->
            "This provider says this title needs a paid plan or rental (HTTP 402). " +
                "Check your subscription, or try another server."
        httpStatus == 404 -> "This provider no longer offers this stream (HTTP 404). Try another server."
        httpStatus == 410 -> "This provider no longer offers this stream (HTTP 410). Try another server."
        httpStatus == 416 ->
            "This provider cannot serve the requested part of the stream (HTTP 416). " +
                "Retry, or try another server."
        httpStatus == 429 -> "This provider is rate-limiting playback (HTTP 429). Wait a moment, then retry."
        httpStatus in 400..499 ->
            "This provider rejected the stream (HTTP $httpStatus). Try another server."
        httpStatus in 500..599 -> "This provider's streaming server failed (HTTP $httpStatus). Try again later."
        errorCode in 4000..4999 ->
            "This device cannot decode this stream. The provider's video codec or " +
                "resolution is not supported here \u2014 try another server."
        errorCode in 5000..5999 ->
            "The audio track of this stream could not be played on this device. " +
                "Try another server, or another audio track if one is offered."
        errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
            errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
            "This provider returned a corrupted or malformed stream this player cannot read. " +
                "Try another server."
        errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
            "This provider returned a stream format this player cannot read."
        errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ->
            "Playback fell behind the live window. Retry to rejoin the stream."
        errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_REMOTE_ERROR ->
            "The provider's streaming server reported an error. Try again later, or try another server."
        errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT ->
            "The stream timed out. Check your connection, then retry."
        errorCode in 2000..2999 -> "The stream could not be loaded. Check your connection, then retry."
        errorCode in 1000..1999 ->
            "Playback stopped unexpectedly. Retry, or try another server."
        else -> "Playback failed. Retry, or try another server."
    }
}

/** Licence-path failure text, split by the Widevine/DRM sub-code (6000-6999). */
private fun drmPlaybackErrorText(errorCode: Int, httpStatus: Int?): String {
    if (httpStatus != null) {
        return "This provider rejected the playback licence (HTTP $httpStatus). " +
            "Your sign-in may have expired \u2014 sign in again from Addons, then retry."
    }
    return when (errorCode) {
        androidx.media3.common.PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED ->
            "The playback licence for this title has expired. " +
                "Sign in again from Addons, then retry."
        androidx.media3.common.PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED ->
            "This device is no longer authorised for protected playback with this provider. " +
                "Try another server, or check the provider's device list."
        androidx.media3.common.PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED ->
            "This device could not be provisioned for protected playback. " +
                "Check your connection, restart the app, then retry."
        androidx.media3.common.PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR ->
            "The device's protected-playback system reported an error. " +
                "Restart the device, then retry."
        androidx.media3.common.PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED ->
            "This device does not support this provider's protection scheme. " +
                "Try another server."
        androidx.media3.common.PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED ->
            "Could not obtain a playback licence from this provider. " +
                "Check your connection, sign in again from Addons, then retry."
        else ->
            "Could not obtain a playback licence from this provider. " +
                "Sign in again from Addons, then retry."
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
    if (playbackEnded) return ResumeDecision.Clear
    if (durationMs > 0 && positionMs > 0 && positionMs >= durationMs * FINISHED_FRACTION) {
        return ResumeDecision.Clear
    }
    if (!hasRenderedFirstFrame || errorBeforePlaybackStarted || positionMs <= 0L) {
        return ResumeDecision.Skip
    }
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

