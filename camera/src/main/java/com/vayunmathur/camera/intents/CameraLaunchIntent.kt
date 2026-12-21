package com.vayunmathur.camera.intents

import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.IntentCompat
import com.vayunmathur.library.log.Log

/** Validated launch contract for [com.vayunmathur.camera.MainActivity]. */
sealed interface CameraLaunchRequest {
    /** Standard launcher / camera launch. */
    data object Normal : CameraLaunchRequest

    /** Lockscreen secure camera launch (`STILL_IMAGE_CAMERA_SECURE`). */
    data object SecureCamera : CameraLaunchRequest

    /** Caller requested a single still capture (`ACTION_IMAGE_CAPTURE`). */
    data class ImageCapture(
        val outputUri: Uri?,
    ) : CameraLaunchRequest

    /** Caller requested a video capture (`ACTION_VIDEO_CAPTURE`). */
    data class VideoCapture(
        val outputUri: Uri?,
        val durationLimitSec: Int? = null,
    ) : CameraLaunchRequest

    /** Caller supplied a disallowed or unsafe `EXTRA_OUTPUT` URI. */
    data class InvalidOutputUri(
        val action: String,
        val reason: String,
    ) : CameraLaunchRequest
}

/**
 * Validates exported activity launch intents for `:camera`.
 *
 * `ACTION_IMAGE_CAPTURE` and `ACTION_VIDEO_CAPTURE` accept an optional
 * [MediaStore.EXTRA_OUTPUT] URI that Camera writes captured media into.
 * Unvalidated URIs (such as `file:///data/data/<pkg>/...` or URIs targeting
 * this app's own authority) would let an external caller overwrite private
 * app files. Only external `content://` URIs are accepted.
 */
object CameraLaunchIntent {
    private const val TAG = "CameraLaunchIntent"
    private const val ALLOWED_SCHEME = "content"

    /**
     * Validates an `EXTRA_OUTPUT` URI's [scheme] and [authority] against
     * [ownPackageName]. Returns null when valid, or a short rejection reason.
     */
    fun validateOutputUri(
        scheme: String?,
        authority: String?,
        ownPackageName: String,
    ): String? {
        if (!scheme.equals(ALLOWED_SCHEME, ignoreCase = true)) {
            return "disallowed output URI scheme: ${scheme ?: "<missing>"}"
        }
        val auth = authority?.trim().orEmpty()
        if (auth.isEmpty()) {
            return "missing output URI authority"
        }
        val matchesOwnAuthority =
            ownPackageName.isNotBlank() &&
                (
                    auth.equals(ownPackageName, ignoreCase = true) ||
                        auth.startsWith("$ownPackageName.", ignoreCase = true)
                )
        if (matchesOwnAuthority) {
            return "output URI targets camera's own authority"
        }
        return null
    }

    /** Parses and validates [intent] into a [CameraLaunchRequest]. */
    fun parse(
        intent: Intent?,
        ownPackageName: String,
    ): CameraLaunchRequest {
        val action = intent?.action ?: return CameraLaunchRequest.Normal
        return when (action) {
            MediaStore.ACTION_IMAGE_CAPTURE ->
                parseCaptureRequest(
                    action = action,
                    intent = intent,
                    ownPackageName = ownPackageName,
                    onValid = CameraLaunchRequest::ImageCapture,
                )
            MediaStore.ACTION_VIDEO_CAPTURE ->
                parseCaptureRequest(
                    action = action,
                    intent = intent,
                    ownPackageName = ownPackageName,
                    onValid = { uri ->
                        val limit =
                            intent
                                .getIntExtra(MediaStore.EXTRA_DURATION_LIMIT, 0)
                                .takeIf { it > 0 }
                        CameraLaunchRequest.VideoCapture(uri, limit)
                    },
                )
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE -> CameraLaunchRequest.SecureCamera
            else -> CameraLaunchRequest.Normal
        }
    }

    private fun parseCaptureRequest(
        action: String,
        intent: Intent,
        ownPackageName: String,
        onValid: (Uri?) -> CameraLaunchRequest,
    ): CameraLaunchRequest {
        val outputUri =
            IntentCompat.getParcelableExtra(
                intent,
                MediaStore.EXTRA_OUTPUT,
                Uri::class.java,
            )
        if (outputUri != null) {
            val rejection = validateOutputUri(outputUri.scheme, outputUri.authority, ownPackageName)
            if (rejection != null) {
                Log.status(TAG, "Rejecting $action EXTRA_OUTPUT: $rejection")
                return CameraLaunchRequest.InvalidOutputUri(action, rejection)
            }
        }
        return onValid(outputUri)
    }
}
