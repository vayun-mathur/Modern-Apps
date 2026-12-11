package com.vayunmathur.files.platform

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.MediaStore
import com.vayunmathur.files.data.FilesPrefs
import com.vayunmathur.library.log.Log
import java.io.File
import java.util.zip.ZipFile

private const val TAG_LISTING = "FilesListing"

/**
 * Stateless helpers behind [FilesViewModel]'s home screen and zip browsing, split out
 * so the ViewModel file stays under the FileLength limit. Pure functions where
 * possible; the MediaStore queries take a [Context] instead of reaching for one.
 */

private const val MEDIA_QUERY_LIMIT = 2000
private const val RECENT_ITEMS_LIMIT = 40

internal fun File.toBrowserItem() =
    FileBrowserItem(
        name = name,
        isDirectory = isDirectory,
        size = if (isFile) length() else null,
        realFile = this,
        zipInnerPath = null,
        key = absolutePath,
        lastModified = lastModified(),
    )

internal fun queryCategoryItems(
    context: Context,
    category: FileCategory,
): List<FileBrowserItem> =
    when (category) {
        FileCategory.IMAGES ->
            queryMediaItems(
                context,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                null,
                null,
                MEDIA_QUERY_LIMIT,
            )
        FileCategory.VIDEOS ->
            queryMediaItems(
                context,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                null,
                null,
                MEDIA_QUERY_LIMIT,
            )
        FileCategory.AUDIO ->
            queryMediaItems(
                context,
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                null,
                null,
                MEDIA_QUERY_LIMIT,
            )
        FileCategory.DOCUMENTS -> {
            val mimes =
                arrayOf(
                    "application/pdf",
                    "application/msword",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.ms-excel",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/vnd.ms-powerpoint",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    "text/plain",
                    "text/markdown",
                    "text/csv",
                    "application/rtf",
                )
            val selection =
                mimes.joinToString(" OR ") {
                    "${MediaStore.Files.FileColumns.MIME_TYPE}=?"
                }
            queryMediaItems(
                context,
                MediaStore.Files.getContentUri("external"),
                selection,
                mimes,
                MEDIA_QUERY_LIMIT,
            )
        }
        FileCategory.DOWNLOADS -> emptyList()
    }

internal fun queryRecentItems(context: Context): List<FileBrowserItem> =
    queryMediaItems(
        context,
        MediaStore.Files.getContentUri("external"),
        null,
        null,
        RECENT_ITEMS_LIMIT,
    )

internal fun queryMediaItems(
    context: Context,
    uri: Uri,
    selection: String?,
    args: Array<String>?,
    limit: Int,
): List<FileBrowserItem> {
    val projection = arrayOf(MediaStore.MediaColumns.DATA)
    val sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
    val out = mutableListOf<FileBrowserItem>()
    try {
        context.contentResolver.query(uri, projection, selection, args, sort)?.use { c ->
            readMediaRows(c, out, limit)
        }
    } catch (e: IllegalArgumentException) {
        Log.status(TAG_LISTING, "MediaStore query rejected for $uri", e)
    } catch (e: SecurityException) {
        // MediaStore denies the query outright when media permission is
        // revoked; an empty category beats crashing the home screen.
        Log.status(TAG_LISTING, "MediaStore query denied for $uri", e)
    }
    return out
}

private fun readMediaRows(
    cursor: android.database.Cursor,
    out: MutableList<FileBrowserItem>,
    limit: Int,
) {
    val idx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
    val seen = HashSet<String>()
    while (cursor.moveToNext() && out.size < limit) {
        val path = cursor.getString(idx)
        if (path != null && seen.add(path)) {
            val f = File(path)
            if (f.isFile) out.add(f.toBrowserItem())
        }
    }
}

internal fun loadBookmarkItems(prefs: SharedPreferences): List<FileBrowserItem> =
    loadBookmarkItems(FilesPrefs(prefs).bookmarks)

internal fun loadBookmarkItems(paths: Set<String>): List<FileBrowserItem> =
    paths
        .map { File(it) }
        .filter { it.exists() }
        .sortedBy { it.name.lowercase() }
        .map { it.toBrowserItem() }

/**
 * A plain file name from an untrusted display name, or null when there is none.
 *
 * Display names come from other apps (a share target's provider, a SAF caller),
 * so they are data, not paths: any directory part is dropped and "." / ".."
 * are rejected, keeping the result a single name inside whatever folder the
 * user actually chose.
 */
internal fun sanitizedFileName(rawName: String?): String? {
    val name = rawName?.trim()?.let { File(it).name } ?: return null
    return name.takeIf { it.isNotBlank() && it != "." && it != ".." && '\u0000' !in it }
}

/** A destination in [dir] named [name], suffixed with " (n)" if that already exists. */
internal fun uniqueDestination(
    dir: File,
    name: String,
): File {
    fun occupied(file: File): Boolean =
        java.nio.file.Files
            .exists(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)

    var candidate = File(dir, name)
    if (!occupied(candidate)) return candidate
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var n = 1
    while (occupied(candidate)) {
        candidate = File(dir, "$base ($n)$ext")
        n++
    }
    return candidate
}

internal fun listRealDirItems(
    dir: File,
    showHidden: Boolean,
): Pair<List<FileBrowserItem>, List<FileBrowserItem>> {
    val all = dir.listFiles()?.toList() ?: emptyList()
    val visible = if (showHidden) all else all.filterNot { it.name.startsWith(".") }
    val items = visible.map { it.toBrowserItem() }
    return items.partition { it.isDirectory }
}

/** One zip entry reduced to what the listing needs: where it is and what kind it is. */
private data class ZipListingEntry(
    val fullInner: String,
    val remainder: String,
    val isDirectory: Boolean,
    val size: Long,
)

/** Folders found so far (keyed so duplicate entries share one row) plus file rows. */
private class ZipListingAccumulator(
    private val internalDir: String,
) {
    val dirs = mutableMapOf<String, FileBrowserItem>()
    val files = mutableMapOf<String, FileBrowserItem>()

    fun addDir(first: String) {
        if (dirs.containsKey(first)) return
        val fullInner = joinInner(first)
        dirs[first] =
            FileBrowserItem(
                name = first,
                isDirectory = true,
                size = null,
                realFile = null,
                zipInnerPath = fullInner,
                key = "zip:$fullInner",
            )
    }

    fun addEntry(entry: ZipListingEntry) {
        val slashIdx = entry.remainder.indexOf('/')
        if (slashIdx != -1) {
            val first = entry.remainder.substring(0, slashIdx)
            if (first.isNotEmpty()) addDir(first)
            return
        }
        if (entry.isDirectory) {
            addDir(entry.remainder)
        } else {
            files[entry.remainder] =
                FileBrowserItem(
                    name = entry.remainder,
                    isDirectory = false,
                    size = entry.size.takeIf { it >= 0 },
                    realFile = null,
                    zipInnerPath = entry.fullInner,
                    key = "zip:${entry.fullInner}",
                )
        }
    }

    private fun joinInner(first: String): String = if (internalDir.isEmpty()) first else "$internalDir/$first"
}

/**
 * The canonical segments of a zip entry name, mirroring the `File.canonicalFile`
 * resolution [UnzipWorker] extracts through: empty and "." segments vanish and
 * ".." pops the segment before it. A ".." that climbs past the archive root makes
 * the whole name null — extraction drops such an entry, so browsing hides it too.
 */
private fun normalizedZipSegments(path: String): List<String>? {
    val segments = mutableListOf<String>()
    for (segment in path.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (segments.isEmpty()) return null else segments.removeAt(segments.lastIndex)
            else -> segments.add(segment)
        }
    }
    return segments
}

/** Reduces one raw zip entry name to a listing row, or null when it is not shown here. */
private fun classifyZipEntry(
    rawName: String,
    isDirectory: Boolean,
    size: Long,
    internalDir: String,
): ZipListingEntry? {
    val entrySegments = normalizedZipSegments(rawName)
    val internalSegments = normalizedZipSegments(internalDir)
    val validPrefix =
        entrySegments != null &&
            internalSegments != null &&
            entrySegments.size > internalSegments.size &&
            entrySegments.subList(0, internalSegments.size) == internalSegments
    if (!validPrefix) return null
    val remainder = entrySegments.drop(internalSegments.size).joinToString("/")
    if (remainder.isEmpty()) return null
    val fullInner = entrySegments.joinToString("/")
    return ZipListingEntry(fullInner, remainder, isDirectory, size)
}

internal fun listZipDirItems(
    zipFile: File,
    internalDir: String,
): Pair<List<FileBrowserItem>, List<FileBrowserItem>> {
    return try {
        ZipFile(zipFile).use { zf ->
            // Browse and build rows under the canonical folder, so a folder reached
            // through a non-canonical internal path still keys its children where
            // extraction would put them.
            val canonicalInternal =
                normalizedZipSegments(internalDir)
                    ?.joinToString("/") ?: return emptyList<FileBrowserItem>() to emptyList()
            val acc = ZipListingAccumulator(canonicalInternal)
            for (entry in zf.entries()) {
                classifyZipEntry(entry.name, entry.isDirectory, entry.size, canonicalInternal)
                    ?.let { acc.addEntry(it) }
            }
            // A malformed archive can declare both a file and a folder under the
            // same path (e.g. "foo" and "foo/bar.txt"). Ensure distinct LazyList
            // keys so rendering directories + files together never crashes Compose.
            val files =
                acc.files.values.map { fileItem ->
                    if (fileItem.name in acc.dirs) {
                        fileItem.copy(key = "zip-file:${fileItem.zipInnerPath ?: fileItem.name}")
                    } else {
                        fileItem
                    }
                }
            acc.dirs.values.toList() to files
        }
    } catch (e: java.io.IOException) {
        Log.status(TAG_LISTING, "Failed to read zip listing for ${zipFile.name}", e)
        emptyList<FileBrowserItem>() to emptyList()
    } catch (e: IllegalArgumentException) {
        Log.status(TAG_LISTING, "Malformed zip listing for ${zipFile.name}", e)
        emptyList<FileBrowserItem>() to emptyList()
    }
}
