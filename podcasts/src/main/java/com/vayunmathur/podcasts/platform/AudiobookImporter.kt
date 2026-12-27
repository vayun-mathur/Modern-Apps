package com.vayunmathur.podcasts.platform

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.vayunmathur.library.log.Log
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.ChaptersParser
import com.vayunmathur.podcasts.domain.Mp4ChapterParser
import com.vayunmathur.podcasts.domain.PlaybackDomain
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * SAF importer for local audiobook files (`.m4b`, `.mp3`, `.ogg`, `.opus`, `.flac`)
 * and document trees. Takes persistable read permission, reads embedded metadata and
 * cover art via [MediaMetadataRetriever], and parses `.m4b` chapters via [Mp4ChapterParser].
 */
class AudiobookImporter(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val coversDir = File(appContext.filesDir, COVERS_SUBDIR)

    /** Imports a single SAF audio file URI into an [Audiobook] row, or null if unreadable. */
    suspend fun importFile(
        uri: Uri,
        nowMillis: Long = System.currentTimeMillis(),
    ): Audiobook? =
        withContext(ioDispatcher) {
            takePersistableRead(uri)
            val (displayName, fileSize, mimeType) = queryFileMeta(uri)
            readAudiobook(uri, displayName, fileSize, mimeType, nowMillis)
        }

    /** Imports all supported audiobook files inside a SAF document tree URI. */
    suspend fun importFolder(
        treeUri: Uri,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<Audiobook> =
        withContext(ioDispatcher) {
            takePersistableRead(treeUri)
            val docId =
                try {
                    DocumentsContract.getTreeDocumentId(treeUri)
                } catch (_: IllegalArgumentException) {
                    return@withContext emptyList()
                }
            val imported = ArrayList<Audiobook>()
            walkTree(treeUri, docId, nowMillis, imported, depth = 0)
            imported
        }

    private data class TreeWalkContext(
        val treeUri: Uri,
        val nowMillis: Long,
        val out: MutableList<Audiobook>,
        val depth: Int,
    )

    private fun walkTree(
        treeUri: Uri,
        parentDocId: String,
        nowMillis: Long,
        out: MutableList<Audiobook>,
        depth: Int,
    ) {
        if (depth > MAX_FOLDER_DEPTH || out.size >= MAX_IMPORT_COUNT) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            )
        val walkCtx = TreeWalkContext(treeUri, nowMillis, out, depth)
        try {
            appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                drainTreeCursor(cursor, walkCtx)
            }
        } catch (expected: SecurityException) {
            Log.error(TAG, "SAF tree read denied", expected)
        } catch (expected: IllegalArgumentException) {
            Log.error(TAG, "Invalid SAF tree URI", expected)
        }
    }

    private fun drainTreeCursor(
        cursor: android.database.Cursor,
        walkCtx: TreeWalkContext,
    ) {
        while (cursor.moveToNext() && walkCtx.out.size < MAX_IMPORT_COUNT) {
            val childId = cursor.getString(0) ?: continue
            val name = cursor.getString(1).orEmpty()
            val mime = cursor.getString(2).orEmpty()
            val size = cursor.getLong(3).coerceAtLeast(0L)
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                walkTree(walkCtx.treeUri, childId, walkCtx.nowMillis, walkCtx.out, walkCtx.depth + 1)
            } else if (PlaybackDomain.isSupportedAudiobookFile(name) || mime.startsWith("audio/")) {
                val fileUri = DocumentsContract.buildDocumentUriUsingTree(walkCtx.treeUri, childId)
                readAudiobook(fileUri, name, size, mime.ifBlank { "audio/mp4" }, walkCtx.nowMillis)?.let {
                    walkCtx.out += it
                }
            }
        }
    }

    private fun readAudiobook(
        uri: Uri,
        displayName: String,
        fileSize: Long,
        mimeType: String,
        nowMillis: Long,
    ): Audiobook? {
        val bookId = PlaybackDomain.stableId("book", uri.toString())
        var title = displayName.substringBeforeLast('.').ifBlank { "Audiobook" }
        var author = ""
        var durationMs = 0L
        var coverPath: String? = null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(appContext, uri)
            val metaTitle =
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            if (!metaTitle.isNullOrBlank()) title = metaTitle.trim()
            val metaAuthor =
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_AUTHOR)
            if (!metaAuthor.isNullOrBlank()) author = metaAuthor.trim()
            durationMs =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.coerceAtLeast(0L)
                    ?: 0L
            coverPath = retriever.embeddedPicture?.let { saveCoverBytes(bookId, it) }
        } catch (expected: IllegalArgumentException) {
            Log.debug(TAG, "MediaMetadataRetriever fallback for $uri", expected)
        } catch (expected: RuntimeException) {
            Log.debug(TAG, "MediaMetadataRetriever failed for $uri", expected)
        } finally {
            try {
                retriever.release()
            } catch (_: IOException) {
                // Ignored on cleanup
            }
        }
        val chapters = extractEmbeddedChapters(uri)
        return Audiobook(
            id = bookId,
            title = title,
            author = author,
            contentUri = uri.toString(),
            mimeType = mimeType,
            coverPath = coverPath,
            durationMs = durationMs,
            positionMs = 0L,
            playbackSpeed = PlaybackDomain.DEFAULT_SPEED,
            chaptersJson = ChaptersParser.encodeChapters(chapters),
            fileSizeBytes = fileSize,
            addedAtMillis = nowMillis,
            lastPlayedAtMillis = 0L,
            completed = false,
        )
    }

    private fun extractEmbeddedChapters(uri: Uri): List<ChapterMark> =
        try {
            appContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val size = pfd.statSize
                if (size <= 0L) return emptyList()
                FileInputStream(pfd.fileDescriptor).channel.use { channel ->
                    Mp4ChapterParser.parse(size) { offset, dest, length ->
                        val buf = ByteBuffer.wrap(dest, 0, length)
                        var total = 0
                        while (total < length) {
                            val n = channel.read(buf, offset + total)
                            if (n <= 0) break
                            total += n
                        }
                        total
                    }
                }
            } ?: emptyList()
        } catch (_: IOException) {
            emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }

    private fun saveCoverBytes(
        bookId: String,
        bytes: ByteArray,
    ): String? =
        try {
            coversDir.mkdirs()
            val safeName = bookId.replace(':', '_')
            val out = File(coversDir, "$safeName.jpg")
            out.writeBytes(bytes)
            out.absolutePath
        } catch (_: IOException) {
            null
        }

    private fun takePersistableRead(uri: Uri) {
        try {
            appContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Provider did not grant persistable permission; transient read still works.
        }
    }

    private fun queryFileMeta(uri: Uri): Triple<String, Long, String> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "Audiobook"
        var size = 0L
        val mime = appContext.contentResolver.getType(uri) ?: "audio/mp4"
        try {
            appContext.contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                        size = cursor.getLong(1).coerceAtLeast(0L)
                    }
                }
        } catch (_: SecurityException) {
            // Use fallback values
        }
        return Triple(name, size, mime)
    }

    private companion object {
        const val TAG = "AudiobookImporter"
        const val COVERS_SUBDIR = "audiobook_covers"
        const val MAX_FOLDER_DEPTH = 4
        const val MAX_IMPORT_COUNT = 200
    }
}
