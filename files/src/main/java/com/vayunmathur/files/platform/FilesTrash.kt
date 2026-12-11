package com.vayunmathur.files.platform

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.vayunmathur.library.log.Log
import java.io.File
import java.nio.file.Files

private const val TAG_TRASH = "FilesTrash"

/**
 * System-trash (MediaStore) helpers behind [FilesViewModel]'s trash-first delete.
 *
 * This is the platform trash, not an app-owned `.trash` folder: trashed items live in the
 * shared MediaStore trash with 30-day auto-delete, restore, and per-batch user-consent dialogs.
 * Only MediaStore-indexed files resolve to trashable Uris; directories and unindexed files
 * cannot be trashed and fall back to a permanent-delete confirmation.
 *
 * Implementation lives in `FilesTrashModel.kt`; this file keeps only the stateless
 * helpers so the behaviour layer stays under the function cap.
 */

private const val TRASH_QUERY_LIMIT = 2000
private const val MILLIS_PER_SECOND = 1000L

/**
 * Recursively deletes this file or directory tree without following symlinks.
 *
 * [File.deleteRecursively] walks with `isDirectory`, which follows a symlink to
 * a directory, so permanently deleting a folder that merely contains such a
 * link — or the link itself, which the browser also shows as a folder — would
 * delete the link target's contents outside the deleted tree. A symlink is
 * therefore deleted as a link only, at every level of the tree; everything the
 * link points at is left exactly as it was. Returns true only when every entry
 * in the tree was deleted.
 */
internal fun File.deleteTreeWithoutFollowingLinks(): Boolean {
    val isLink = runCatching { Files.isSymbolicLink(toPath()) }.getOrDefault(false)
    if (isLink || !isDirectory) return delete()
    var allDeleted = true
    val children = listFiles()
    if (children == null) {
        allDeleted = false
    } else {
        for (child in children) {
            if (!child.deleteTreeWithoutFollowingLinks()) allDeleted = false
        }
    }
    return delete() && allDeleted
}

/** MediaStore Uris for the subset of [files] that the platform can trash. */
internal fun resolveTrashableUris(
    context: Context,
    files: List<File>,
): Map<File, Uri> {
    if (files.isEmpty()) return emptyMap()
    val collection = MediaStore.Files.getContentUri("external")
    val out = mutableMapOf<File, Uri>()
    for (file in files) {
        val isLink = runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)
        if (isLink || file.isDirectory) continue
        queryTrashableUri(context, collection, file)?.let { out[file] = it }
    }
    return out
}

/** The MediaStore Uri for one file, or null when it is unindexed or not a media item. */
private fun queryTrashableUri(
    context: Context,
    collection: Uri,
    file: File,
): Uri? =
    try {
        context.contentResolver
            .query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE),
                "${MediaStore.MediaColumns.DATA}=?",
                arrayOf(file.absolutePath),
                null,
            )?.use { c ->
                if (c.moveToFirst()) mediaItemUri(c.getInt(1), c.getLong(0)) else null
            }
    } catch (e: IllegalArgumentException) {
        Log.debug(TAG_TRASH, "MediaStore lookup rejected for ${file.name}", e)
        null
    } catch (e: SecurityException) {
        Log.debug(TAG_TRASH, "MediaStore lookup denied for ${file.name}", e)
        null
    }

/**
 * The per-collection Uri MediaStore's trash/delete requests require. They reject generic
 * `Files` Uris ("All requested items must be Media items"), so non-media files get `null`.
 */
private fun mediaItemUri(
    mediaType: Int,
    id: Long,
): Uri? {
    val collection =
        when (mediaType) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> MediaStore.Images.Media.getContentUri("external")
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.getContentUri("external")
            MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaStore.Audio.Media.getContentUri("external")
            else -> return null
        }
    return android.content.ContentUris.withAppendedId(collection, id)
}

/** All items currently in the system trash, newest first. Files only — the platform trash. */
internal fun queryTrashedItems(
    context: Context,
    limit: Int = TRASH_QUERY_LIMIT,
): List<FileBrowserItem> {
    val collection = MediaStore.Files.getContentUri("external")
    val projection =
        arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
    val queryArgs =
        android.os.Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putString(
                android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            )
            putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, limit)
        }
    val out = mutableListOf<FileBrowserItem>()
    try {
        context.contentResolver.query(collection, projection, queryArgs, null)?.use { c ->
            readTrashRows(c, out)
        }
    } catch (e: IllegalArgumentException) {
        Log.status(TAG_TRASH, "Trashed items query rejected", e)
    } catch (e: SecurityException) {
        Log.status(TAG_TRASH, "Trashed items query denied", e)
    }
    return out
}

private fun readTrashRows(
    cursor: android.database.Cursor,
    out: MutableList<FileBrowserItem>,
) {
    val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
    val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
    val dataIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
    val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
    val dateIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
    val typeIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
    while (cursor.moveToNext()) {
        val data = cursor.getString(dataIdx) ?: continue
        val file = File(data)
        val displayName = cursor.getString(nameIdx) ?: file.name
        val id = cursor.getLong(idIdx)
        val size = if (cursor.isNull(sizeIdx)) null else cursor.getLong(sizeIdx)
        val modified = if (cursor.isNull(dateIdx)) 0L else cursor.getLong(dateIdx) * MILLIS_PER_SECOND
        out.add(
            FileBrowserItem(
                name = displayName,
                isDirectory = false,
                size = size,
                realFile = file,
                zipInnerPath = null,
                key = "trash:$id",
                lastModified = modified,
                mediaUri = mediaItemUri(cursor.getInt(typeIdx), id),
            ),
        )
    }
}
