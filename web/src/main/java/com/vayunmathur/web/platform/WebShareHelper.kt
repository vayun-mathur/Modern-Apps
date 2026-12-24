@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.web.platform

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import com.vayunmathur.library.log.Log
import com.vayunmathur.web.R
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale
import kotlin.uuid.Uuid

private const val TAG = "WebShareHelper"
private const val SHARE_SUBDIR = "web_share"
private const val MAX_TOTAL_SHARE_BYTES = 25 * 1024 * 1024
private const val STALE_SHARE_AGE_MS = 60 * 60 * 1000L

/** File attachment passed from JS `navigator.share({ files })`. */
@Serializable
data class WebShareFilePayload(
    val name: String,
    val type: String = "application/octet-stream",
    val dataBase64: String,
)

/** Payload passed from JS `navigator.share(data)`. */
@Serializable
data class WebShareRequest(
    val title: String? = null,
    val text: String? = null,
    val url: String? = null,
    val files: List<WebShareFilePayload> = emptyList(),
)

/**
 * Implements the W3C Web Share API (`navigator.share` / `navigator.canShare`) via Android's
 * system chooser (`Intent.ACTION_SEND` / `Intent.ACTION_SEND_MULTIPLE`) and `FileProvider`
 * scoped strictly to `cacheDir/web_share/`.
 */
internal class WebShareHelper(
    private val context: Context,
    private val uriResolver: (Context, File) -> Uri = { ctx, file ->
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
    },
    private val intentLauncher: (Context, Intent) -> Unit = { ctx, chooser ->
        ctx.startActivity(chooser)
    },
) {
    /** Validates whether [req] is shareable per W3C Web Share §3.1. */
    fun canShare(req: WebShareRequest): Boolean {
        val hasText = !req.title.isNullOrBlank() || !req.text.isNullOrBlank() || !req.url.isNullOrBlank()
        val hasFiles = req.files.isNotEmpty()
        if (!hasText && !hasFiles) return false
        if (!req.url.isNullOrBlank() && !isShareableUrl(req.url)) return false
        return true
    }

    /** Builds the chooser [Intent] for [req] (writing any shared files to `cacheDir/web_share/`) and launches it. */
    fun share(req: WebShareRequest): Intent {
        if (!canShare(req)) {
            throw WebUsbException("TypeError", "No valid share data provided")
        }
        val intent = buildShareIntent(req)
        val chooserTitle = context.getString(R.string.webshare_chooser_title)
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { intentLauncher(context, chooser) }.onFailure { e ->
            Log.error(TAG, "Web Share chooser launch failed", e)
            throw WebUsbException("AbortError", "Unable to open share sheet")
        }
        return intent
    }

    internal fun buildShareIntent(req: WebShareRequest): Intent {
        val combinedText = buildCombinedText(req.text, req.url)
        if (req.files.isEmpty()) {
            return Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                if (!req.title.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, req.title)
                if (combinedText.isNotBlank()) putExtra(Intent.EXTRA_TEXT, combinedText)
            }
        }

        val shareDir = prepareShareDir()
        var totalBytes = 0
        val uris = ArrayList<Uri>(req.files.size)
        val mimeTypes = LinkedHashSet<String>()

        for (filePayload in req.files) {
            val bytes = try {
                Base64.decode(filePayload.dataBase64, Base64.DEFAULT)
            } catch (_: IllegalArgumentException) {
                throw WebUsbException("TypeError", "Invalid file payload")
            }
            totalBytes += bytes.size
            if (totalBytes > MAX_TOTAL_SHARE_BYTES) {
                throw WebUsbException("NotAllowedError", "Shared files exceed 25 MB limit")
            }
            val safeName = BrowserUtils.sanitizeDownloadFileName(filePayload.name.ifBlank { "shared_file" })
            val outFile = File(shareDir, safeName)
            outFile.writeBytes(bytes)
            uris += uriResolver(context, outFile)
            mimeTypes += filePayload.type.takeIf { it.isNotBlank() && it.contains('/') } ?: "application/octet-stream"
        }

        val resolvedMime = when {
            mimeTypes.size == 1 -> mimeTypes.first()
            mimeTypes.all { it.startsWith("image/") } -> "image/*"
            mimeTypes.all { it.startsWith("video/") } -> "video/*"
            mimeTypes.all { it.startsWith("audio/") } -> "audio/*"
            mimeTypes.all { it.startsWith("text/") } -> "text/*"
            else -> "*/*"
        }

        val action = if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE
        return Intent(action).apply {
            type = resolvedMime
            if (!req.title.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, req.title)
            if (combinedText.isNotBlank()) putExtra(Intent.EXTRA_TEXT, combinedText)
            if (uris.size == 1) {
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = ClipData.newRawUri(null, uris.first())
            } else {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = ClipData.newRawUri(null, uris.first()).apply {
                    for (i in 1 until uris.size) addItem(ClipData.Item(uris[i]))
                }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun prepareShareDir(): File {
        val root = File(context.cacheDir, SHARE_SUBDIR).apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - STALE_SHARE_AGE_MS
        root.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) runCatching { child.deleteRecursively() }
        }
        return File(root, Uuid.random().toString()).apply { mkdirs() }
    }

    companion object {
        internal fun buildCombinedText(text: String?, url: String?): String =
            listOfNotNull(
                text?.takeIf { it.isNotBlank() },
                url?.takeIf { it.isNotBlank() },
            ).joinToString("\n")

        internal fun isShareableUrl(url: String): Boolean {
            val lower = url.trim().lowercase(Locale.ROOT)
            return lower.startsWith("https://") || lower.startsWith("http://") || lower.startsWith("mailto:")
        }
    }
}
