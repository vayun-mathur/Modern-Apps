package com.vayunmathur.photos.intents

import android.content.Intent
import android.net.Uri
import com.vayunmathur.photos.domain.EditorLaunchMode

/**
 * Validated launch payload for [com.vayunmathur.photos.ui.EditActivity] and
 * [com.vayunmathur.photos.ui.VideoEditActivity].
 */
data class ValidatedEditRequest(
    val photoId: Long,
    val photoUri: String?,
    val mode: EditorLaunchMode = EditorLaunchMode.Advanced,
)

/**
 * Returns true only for external `content://` media URIs that do not bounce back
 * into this app's own `FileProvider` authority. Rejects `file://`, `http://`,
 * `https://`, `javascript:`, and blank/malformed authorities.
 */
fun isSafeMediaUri(uri: Uri?, packageName: String): Boolean {
    if (uri == null) return false
    if (!uri.scheme.equals("content", ignoreCase = true)) return false
    val authority = uri.authority?.takeIf { it.isNotBlank() } ?: return false
    val ownFileProvider = "$packageName.fileprovider"
    return !authority.equals(ownFileProvider, ignoreCase = true)
}

/** Validates an incoming `ACTION_VIEW` intent for [com.vayunmathur.photos.MainActivity]. */
fun validateViewIntent(intent: Intent?, packageName: String): Uri? {
    if (intent?.action != Intent.ACTION_VIEW) return null
    val uri = intent.data ?: return null
    return uri.takeIf { isSafeMediaUri(it, packageName) }
}

/**
 * Validates an incoming internal (`photo_id` extra) or exported (`ACTION_EDIT` /
 * `ACTION_VIEW` with `content://` data URI) launch intent for the photo/video editors.
 */
fun validateEditIntent(intent: Intent?, packageName: String): ValidatedEditRequest? {
    if (intent == null) return null
    val mode = EditorLaunchMode.fromWireValue(intent.getStringExtra(EditorLaunchMode.EXTRA_KEY))
    val extraId = intent.getLongExtra("photo_id", -1L)
    if (extraId > 0L) {
        return ValidatedEditRequest(photoId = extraId, photoUri = null, mode = mode)
    }
    val action = intent.action
    if (action == Intent.ACTION_EDIT || action == Intent.ACTION_VIEW) {
        val uri = intent.data?.takeIf { isSafeMediaUri(it, packageName) } ?: return null
        return ValidatedEditRequest(photoId = -1L, photoUri = uri.toString(), mode = mode)
    }
    return null
}
