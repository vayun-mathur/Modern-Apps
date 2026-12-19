package com.vayunmathur.library.rageshake

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream

/** One user-attached image, video, or audio file bundled under `attachments/` in `rageshake.zip`. */
data class RageShakeAttachment(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val bytes: ByteArray,
) {
    val isImage: Boolean get() = mimeType.startsWith("image/", ignoreCase = true)
    val isVideo: Boolean get() = mimeType.startsWith("video/", ignoreCase = true)
    val isAudio: Boolean get() = mimeType.startsWith("audio/", ignoreCase = true)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RageShakeAttachment) return false
        return id == other.id &&
            displayName == other.displayName &&
            mimeType == other.mimeType &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

/** Result of reading user-picked media URIs with the 20 MiB total cap enforced. */
internal data class AttachmentLoadResult(
    val loaded: List<RageShakeAttachment>,
    val skippedTooLarge: Int,
)

internal object RageShakeAttachmentLoader {
    /** Total attachment budget across all user-added media (keeps zip under the 25 MiB server cap). */
    const val MAX_TOTAL_ATTACHMENT_BYTES = 20 * 1024 * 1024
    private val SAFE_CHARS = Regex("[^a-zA-Z0-9._-]")

    fun loadFromUris(
        context: Context,
        uris: List<Uri>,
        existingBytes: Int,
    ): AttachmentLoadResult {
        val loaded = mutableListOf<RageShakeAttachment>()
        var used = existingBytes
        var skipped = 0
        val resolver = context.contentResolver
        for (uri in uris) {
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val name = queryDisplayName(context, uri) ?: fallbackName(mime, loaded.size + 1)
            val remaining = MAX_TOTAL_ATTACHMENT_BYTES - used
            if (remaining <= 0) {
                skipped++
                continue
            }
            val bytes = readCapped(context, uri, remaining)
            if (bytes == null) {
                skipped++
                continue
            }
            used += bytes.size
            loaded +=
                RageShakeAttachment(
                    id = "${uri}_${System.nanoTime()}",
                    displayName = name,
                    mimeType = mime,
                    bytes = bytes,
                )
        }
        return AttachmentLoadResult(loaded, skipped)
    }

    fun uniqueZipEntryName(
        displayName: String,
        usedNames: MutableSet<String>,
    ): String {
        val cleaned =
            SAFE_CHARS
                .replace(displayName.trim(), "_")
                .trim('.', '_')
                .take(80)
                .ifEmpty { "attachment.bin" }
        if (usedNames.add(cleaned)) return "attachments/$cleaned"
        val dot = cleaned.lastIndexOf('.')
        val stem = if (dot > 0) cleaned.substring(0, dot) else cleaned
        val ext = if (dot > 0) cleaned.substring(dot) else ""
        var suffix = 2
        while (true) {
            val candidate = "${stem}_$suffix$ext"
            if (usedNames.add(candidate)) return "attachments/$candidate"
            suffix++
        }
    }

    private fun queryDisplayName(
        context: Context,
        uri: Uri,
    ): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()

    private fun fallbackName(
        mime: String,
        index: Int,
    ): String =
        when {
            mime.startsWith("image/") -> "image_$index.jpg"
            mime.startsWith("video/") -> "video_$index.mp4"
            mime.startsWith("audio/") -> "audio_$index.m4a"
            else -> "attachment_$index.bin"
        }

    private fun readCapped(
        context: Context,
        uri: Uri,
        maxBytes: Int,
    ): ByteArray? =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }.getOrNull()
}
