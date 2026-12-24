package com.vayunmathur.web.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.WebChromeClient
import androidx.activity.result.contract.ActivityResultContract
import com.vayunmathur.web.domain.FilePickerAcceptTypes

/**
 * Parameters describing a direct system document picker launch built from a WebView
 * `WebChromeClient.FileChooserParams`.
 */
data class FilePickerRequest(
    val primaryMimeType: String,
    val extraMimeTypes: Array<String>? = null,
    val allowMultiple: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FilePickerRequest) return false
        return primaryMimeType == other.primaryMimeType &&
            extraMimeTypes.contentEquals(other.extraMimeTypes) &&
            allowMultiple == other.allowMultiple
    }

    override fun hashCode(): Int {
        var result = primaryMimeType.hashCode()
        result = 31 * result + (extraMimeTypes?.contentHashCode() ?: 0)
        result = 31 * result + allowMultiple.hashCode()
        return result
    }
}

/**
 * Launches Android's system document picker (`ACTION_OPEN_DOCUMENT`) directly with properly
 * resolved `Intent.type`, optional `Intent.EXTRA_MIME_TYPES`, and `Intent.EXTRA_ALLOW_MULTIPLE`.
 */
internal class FilePickerContract : ActivityResultContract<FilePickerRequest, Array<Uri>?>() {
    override fun createIntent(context: Context, input: FilePickerRequest): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = input.primaryMimeType
            if (!input.extraMimeTypes.isNullOrEmpty()) {
                putExtra(Intent.EXTRA_MIME_TYPES, input.extraMimeTypes)
            }
            if (input.allowMultiple) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Array<Uri>? {
        if (resultCode != Activity.RESULT_OK || intent == null) return null
        val clip = intent.clipData
        if (clip != null && clip.itemCount > 0) {
            val uris = buildList {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let(::add)
                }
            }
            return uris.takeIf { it.isNotEmpty() }?.toTypedArray()
        }
        return intent.data?.let { arrayOf(it) }
    }
}

/** Best-effort read of the chooser's accept list; platform getters must not crash the picker. */
internal fun WebChromeClient.FileChooserParams.safeAcceptTypes(): Array<String> =
    runCatching { acceptTypes ?: emptyArray() }.getOrDefault(emptyArray())

/** Best-effort read of the chooser mode; defaults to single selection. */
internal fun WebChromeClient.FileChooserParams.isMultipleSelection(): Boolean =
    runCatching { mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE }.getOrDefault(false)

/** Converts WebView's [WebChromeClient.FileChooserParams] into a safe [FilePickerRequest]. */
internal fun WebChromeClient.FileChooserParams.toFilePickerRequest(): FilePickerRequest {
    val (primaryMime, extraMimes) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(
        acceptTypes = safeAcceptTypes(),
        extensionLookup = { ext -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) },
    )
    return FilePickerRequest(
        primaryMimeType = primaryMime,
        extraMimeTypes = extraMimes,
        allowMultiple = isMultipleSelection(),
    )
}
