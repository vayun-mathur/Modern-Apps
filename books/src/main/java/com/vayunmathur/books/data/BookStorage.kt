package com.vayunmathur.books.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.CbzParseResult
import com.vayunmathur.books.domain.CbzParser
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.books.domain.EpubParseResult
import com.vayunmathur.books.domain.EpubParser
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Outcome of importing a local EPUB or CBZ file into app-private storage. */
sealed interface BookImportResult {
    /** Archive imported and parsed cleanly into an unsaved [BookEntity]. */
    data class Success(
        val entity: BookEntity,
    ) : BookImportResult

    /** Archive could not be opened, exceeded size bounds, or failed format validation. */
    data class Failure(
        val reason: String,
    ) : BookImportResult
}

/**
 * Owns app-private storage for imported books (`files/books/`) and extracted cover thumbnails
 * (`files/covers/`), plus memory-safe downsampled bitmap decoding.
 */
class BookStorage(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val booksDir: File = File(appContext.filesDir, BOOKS_DIR_NAME)
    private val coversDir: File = File(appContext.filesDir, COVERS_DIR_NAME)

    /** Resolves a stored book [fileName] inside `files/books/`, rejecting any path traversal. */
    fun resolveBookFile(fileName: String): File? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\')) return null
        val candidate = File(booksDir, fileName)
        return try {
            val base = booksDir.canonicalPath
            val resolved = candidate.canonicalFile
            if (resolved.path.startsWith("$base${File.separator}")) resolved else null
        } catch (_: IOException) {
            null
        }
    }

    /** Resolves an optional cover thumbnail file inside `files/covers/`, rejecting traversal. */
    fun resolveCoverFile(coverFileName: String?): File? {
        if (coverFileName.isNullOrBlank() || coverFileName.contains('/') || coverFileName.contains('\\')) {
            return null
        }
        val candidate = File(coversDir, coverFileName)
        if (!candidate.isFile) return null
        return try {
            val base = coversDir.canonicalPath
            val resolved = candidate.canonicalFile
            if (resolved.path.startsWith("$base${File.separator}")) resolved else null
        } catch (_: IOException) {
            null
        }
    }

    /** Removes both the archive file and its cover thumbnail (if any) from private storage. */
    fun deleteBookFiles(
        fileName: String,
        coverFileName: String?,
    ) {
        resolveBookFile(fileName)?.delete()
        resolveCoverFile(coverFileName)?.delete()
    }

    /**
     * Copies [uri] into app-private storage in bounded chunks, detects EPUB vs CBZ, extracts
     * metadata and a downsampled cover thumbnail, and cleans up staged files on failure.
     */
    fun importFromUri(
        uri: Uri,
        defaultComicMode: ComicReadingMode,
        nowMillis: Long = System.currentTimeMillis(),
    ): BookImportResult {
        booksDir.mkdirs()
        coversDir.mkdirs()
        val displayName = queryDisplayName(uri)
        val mimeType =
            appContext.contentResolver
                .getType(uri)
                .orEmpty()
                .lowercase()
        val stagedFile = File(booksDir, "staging_${UUID.randomUUID()}.tmp")
        val copiedBytes = copyUriToFile(uri, stagedFile)
        if (copiedBytes <= 0L) {
            stagedFile.delete()
            return BookImportResult.Failure("Could not read file")
        }
        val fallbackTitle = displayName.substringBeforeLast('.').ifBlank { DEFAULT_TITLE }
        val request =
            StagedImportRequest(
                stagedFile = stagedFile,
                preferredFormat = detectPreferredFormat(displayName, mimeType),
                fallbackTitle = fallbackTitle,
                fileSizeBytes = copiedBytes,
                defaultComicMode = defaultComicMode,
                nowMillis = nowMillis,
            )
        return finalizeImport(request)
    }

    private fun finalizeImport(request: StagedImportRequest): BookImportResult {
        val candidates =
            if (request.preferredFormat == BookFormat.CBZ) {
                listOf(BookFormat.CBZ, BookFormat.EPUB)
            } else {
                listOf(BookFormat.EPUB, BookFormat.CBZ)
            }
        for (format in candidates) {
            val result = tryParseFormat(request, format)
            if (result != null) return result
        }
        request.stagedFile.delete()
        return BookImportResult.Failure("Unsupported or corrupted EPUB/CBZ file")
    }

    private fun tryParseFormat(
        request: StagedImportRequest,
        format: BookFormat,
    ): BookImportResult.Success? =
        when (format) {
            BookFormat.EPUB -> parseAndCommitEpub(request)
            BookFormat.CBZ -> parseAndCommitCbz(request)
        }

    private fun parseAndCommitEpub(request: StagedImportRequest): BookImportResult.Success? {
        val parsed =
            EpubParser.parseMetadata(request.stagedFile, request.fallbackTitle) as? EpubParseResult.Success
                ?: return null
        val finalName = "${UUID.randomUUID()}.epub"
        val finalFile = File(booksDir, finalName)
        if (!moveFile(request.stagedFile, finalFile)) return null
        val coverBytes = parsed.book.coverEntryPath?.let { EpubParser.extractEntryBytes(finalFile, it) }
        val coverName = coverBytes?.let { saveCoverThumbnail(it) }
        return BookImportResult.Success(
            BookEntity(
                title = parsed.book.title,
                author = parsed.book.author,
                format = BookFormat.EPUB.name,
                fileName = finalName,
                coverFileName = coverName,
                chapterCount = parsed.book.spine.size,
                pageCount = 0,
                addedAtMillis = request.nowMillis,
                lastOpenedAtMillis = request.nowMillis,
                fileSizeBytes = request.fileSizeBytes,
            ),
        )
    }

    private fun parseAndCommitCbz(request: StagedImportRequest): BookImportResult.Success? {
        val parsed =
            CbzParser.parse(request.stagedFile, request.fallbackTitle) as? CbzParseResult.Success
                ?: return null
        val finalName = "${UUID.randomUUID()}.cbz"
        val finalFile = File(booksDir, finalName)
        if (!moveFile(request.stagedFile, finalFile)) return null
        val coverBytes = parsed.comic.coverEntryPath?.let { CbzParser.readPageBytes(finalFile, it) }
        val coverName = coverBytes?.let { saveCoverThumbnail(it) }
        return BookImportResult.Success(
            BookEntity(
                title = parsed.comic.title,
                author = parsed.comic.author,
                format = BookFormat.CBZ.name,
                fileName = finalName,
                coverFileName = coverName,
                chapterCount = 0,
                pageCount = parsed.comic.pageEntryPaths.size,
                comicMode = request.defaultComicMode.name,
                addedAtMillis = request.nowMillis,
                lastOpenedAtMillis = request.nowMillis,
                fileSizeBytes = request.fileSizeBytes,
            ),
        )
    }

    private fun copyUriToFile(
        uri: Uri,
        target: File,
    ): Long =
        try {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output -> streamCopyBounded(input, output) }
            } ?: -1L
        } catch (e: IOException) {
            Log.status(TAG, "Failed copying imported file", e)
            -1L
        } catch (e: SecurityException) {
            Log.status(TAG, "Permission denied reading imported URI", e)
            -1L
        }

    private fun streamCopyBounded(
        input: java.io.InputStream,
        output: FileOutputStream,
    ): Long {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAX_IMPORT_BYTES) {
                Log.status(TAG, "Import rejected: exceeded size cap")
                return -1L
            }
            output.write(buffer, 0, read)
        }
        return total
    }

    private fun saveCoverThumbnail(rawBytes: ByteArray): String? {
        val bitmap = decodeDownsampledBitmap(rawBytes, COVER_MAX_DIMENSION_PX) ?: return null
        val fileName = "cover_${UUID.randomUUID()}.jpg"
        val outFile = File(coversDir, fileName)
        return try {
            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, COVER_JPEG_QUALITY, out)
            }
            fileName
        } catch (e: IOException) {
            Log.status(TAG, "Failed writing cover thumbnail", e)
            outFile.delete()
            null
        } finally {
            bitmap.recycle()
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        val fromCursor =
            try {
                val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
                appContext.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        return fromCursor?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

    private fun detectPreferredFormat(
        displayName: String,
        mimeType: String,
    ): BookFormat {
        val lowerName = displayName.lowercase()
        return when {
            lowerName.endsWith(".cbz") || mimeType.contains("comicbook") || mimeType.contains("cbz") ->
                BookFormat.CBZ
            else -> BookFormat.EPUB
        }
    }

    private fun moveFile(
        source: File,
        dest: File,
    ): Boolean {
        if (source.renameTo(dest)) return true
        return try {
            source.copyTo(dest, overwrite = true)
            source.delete()
            true
        } catch (e: IOException) {
            Log.status(TAG, "Failed moving staged archive into books dir", e)
            dest.delete()
            false
        }
    }

    private data class StagedImportRequest(
        val stagedFile: File,
        val preferredFormat: BookFormat,
        val fallbackTitle: String,
        val fileSizeBytes: Long,
        val defaultComicMode: ComicReadingMode,
        val nowMillis: Long,
    )

    /** Memory-safe bitmap decoding helpers and storage constants. */
    companion object {
        private const val TAG = "BookStorage"
        private const val BOOKS_DIR_NAME = "books"
        private const val COVERS_DIR_NAME = "covers"
        private const val DEFAULT_TITLE = "Untitled"
        private const val COPY_BUFFER_BYTES = 16 * 1024
        private const val MAX_IMPORT_BYTES = 512L * 1024L * 1024L
        private const val COVER_MAX_DIMENSION_PX = 480
        private const val COVER_JPEG_QUALITY = 85

        /**
         * Decodes [bytes] using a two-pass `inJustDecodeBounds` + power-of-2 `inSampleSize` read
         * so high-resolution comic scans cannot trigger out-of-memory errors.
         */
        fun decodeDownsampledBitmap(
            bytes: ByteArray,
            maxDimensionPx: Int,
        ): Bitmap? {
            if (bytes.isEmpty() || maxDimensionPx <= 0) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val width = bounds.outWidth
            val height = bounds.outHeight
            if (width <= 0 || height <= 0) return null
            var sampleSize = 1
            while ((width / sampleSize) > maxDimensionPx * 2 || (height / sampleSize) > maxDimensionPx * 2) {
                sampleSize *= 2
            }
            val decodeOpts =
                BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }
    }
}
