package com.vayunmathur.uniflix.ui

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource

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

/**
 * Whether a failure class is worth one automatic resolve from another
 * provider: licence, HTTP and network classes only. Device-bound DRM
 * failures (unsupported scheme, provisioning, system error, revoked
 * device) fail identically on every provider, so they surface at once.
 */
internal fun isProviderFallbackEligible(
    errorCode: Int,
    httpStatus: Int?,
    isDrm: Boolean,
): Boolean = when {
    httpStatus != null -> true
    isDrm -> errorCode !in DEVICE_BOUND_DRM_CODES
    errorCode in 2000..2999 -> true
    else -> false
}

/** Widevine failures bound to this device, not to any one provider. */
private val DEVICE_BOUND_DRM_CODES: Set<Int> = setOf(
    androidx.media3.common.PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED,
    androidx.media3.common.PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED,
    androidx.media3.common.PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR,
    androidx.media3.common.PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED,
)

/** Classifies [error] once so the player, fallback and error panel agree. */
internal fun playbackFailure(error: androidx.media3.common.PlaybackException): PlaybackFailure {
    val httpStatus = playbackHttpStatus(error)
    val isDrm =
        error.errorCode in 6000..6999 ||
            generateSequence<Throwable>(error) { it.cause }
                .take(CAUSE_CHAIN_DEPTH)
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
internal fun playbackErrorText(error: androidx.media3.common.PlaybackException): String = playbackFailure(error).text

/** Maps a classified playback failure (Media3 error code + buried HTTP status) to text. */
internal fun playbackErrorText(
    errorCode: Int,
    httpStatus: Int?,
    isDrm: Boolean,
): String {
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
private fun drmPlaybackErrorText(
    errorCode: Int,
    httpStatus: Int?,
): String {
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
