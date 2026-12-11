package com.vayunmathur.files.data.saf

import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

/**
 * Maps between real [File]s and the platform ExternalStorageProvider's document IDs, so the SAF
 * picker can hand back the same provider-backed `content://com.android.externalstorage.documents`
 * URIs that DocumentsUI returns. Those URIs are queryable via [DocumentsContract] and support
 * persistable permission grants — unlike `file://` or one-shot FileProvider URIs.
 *
 * A document ID is `"<volumeId>:<relativePath>"`, e.g. `primary:Download/report.pdf`. The primary
 * shared volume uses the id `primary`; other volumes use their StorageVolume UUID (the same id
 * ExternalStorageProvider itself uses).
 */
object StorageUris {
    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /** Document id (e.g. `primary:Pictures/a.jpg`) for [file], or null if it isn't on a known volume. */
    fun documentIdFor(
        context: Context,
        file: File,
    ): String? {
        val sm = context.getSystemService(StorageManager::class.java) ?: return null
        val path = file.absolutePath
        // Longest matching volume root wins (handles nested mount points deterministically).
        val best =
            sm.storageVolumes
                .mapNotNull { vol -> vol.directory?.let { it to vol } }
                .filter { (dir, _) -> path == dir.absolutePath || path.startsWith(dir.absolutePath + "/") }
                .maxByOrNull { (dir, _) -> dir.absolutePath.length }
                ?: return null
        val (dir, vol) = best
        val volumeId = if (vol.isPrimary) "primary" else (vol.uuid ?: return null)
        val relative = path.removePrefix(dir.absolutePath).trimStart('/')
        return "$volumeId:$relative"
    }

    /** Provider-backed single-document URI for [file], or null if it isn't on a known volume. */
    fun documentUriFor(
        context: Context,
        file: File,
    ): Uri? =
        documentIdFor(context, file)?.let {
            DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, it)
        }

    /** Volume id and relative path of a tree document id, split at the first colon only. */
    internal fun volumeAndRelative(documentId: String): Pair<String, String>? {
        val colon = documentId.indexOf(':')
        if (colon <= 0) return null
        return documentId.substring(0, colon) to documentId.substring(colon + 1)
    }

    /**
     * The [File] a tree [uri] points at, or null when its volume is unknown.
     *
     * The inverse of [treeUriFor]: the volume part selects the storage volume
     * (an SD card's UUID is not the primary volume), and everything after the
     * first colon is the path inside it, colons in folder names included.
     */
    fun fileForTreeUri(
        context: Context,
        uri: Uri,
    ): File? {
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        val (volumeId, relative) = documentId?.let(::volumeAndRelative) ?: return null
        val sm = context.getSystemService(StorageManager::class.java) ?: return null
        val root =
            sm.storageVolumes
                .firstOrNull { vol ->
                    if (volumeId == "primary") vol.isPrimary else vol.uuid == volumeId
                }?.directory ?: return null
        return resolveInsideRoot(root, relative)
    }

    /** Resolves [relative] inside [root], returning null if it climbs outside [root]. */
    internal fun resolveInsideRoot(
        root: File,
        relative: String,
    ): File? {
        if (relative.isEmpty()) return root
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val resolved =
            runCatching { File(rootCanonical, relative).canonicalFile }.getOrNull()
                ?: return null
        val prefix =
            if (rootCanonical.path.endsWith(File.separator)) {
                rootCanonical.path
            } else {
                rootCanonical.path + File.separator
            }
        val inside = resolved.path == rootCanonical.path || resolved.path.startsWith(prefix)
        return resolved.takeIf { inside }
    }

    /** Provider-backed tree URI for directory [dir], or null if it isn't on a known volume. */
    fun treeUriFor(
        context: Context,
        dir: File,
    ): Uri? =
        documentIdFor(context, dir)?.let {
            DocumentsContract.buildTreeDocumentUri(EXTERNAL_STORAGE_AUTHORITY, it)
        }

    /**
     * Fallback URI for a plain (non-privileged) `GET_CONTENT` response, where we can't grant a
     * provider URI. Returns a FileProvider URI the caller can read via a one-shot grant.
     */
    fun fileProviderUriFor(
        context: Context,
        file: File,
    ): Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun mimeTypeOf(file: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: "application/octet-stream"

    /**
     * Whether [file] satisfies the caller's requested MIME constraints. [filters] come from the
     * request's `type` plus `EXTRA_MIME_TYPES`; an empty list means "any".
     */
    fun matchesMime(
        file: File,
        filters: List<String>,
    ): Boolean {
        if (filters.isEmpty() || filters.any { it == "*/*" }) return true
        val mime = mimeTypeOf(file)
        return filters.any { filter -> mimeMatches(filter, mime) }
    }

    private fun mimeMatches(
        filter: String,
        mime: String,
    ): Boolean {
        val normalizedFilter = filter.substringBefore(';').trim().lowercase()
        val normalizedMime = mime.substringBefore(';').trim().lowercase()
        if (normalizedFilter == normalizedMime) return true
        val slash = normalizedFilter.indexOf('/')
        if (slash < 0) return false
        val fType = normalizedFilter.substring(0, slash)
        val fSub = normalizedFilter.substring(slash + 1)
        if (fType != "*" && !normalizedMime.startsWith("$fType/")) return false
        return fSub == "*" || normalizedMime.endsWith("/$fSub")
    }
}
