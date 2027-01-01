package com.vayunmathur.musichoarder.platform

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import com.vayunmathur.library.log.Log
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.AudioTags
import com.vayunmathur.musichoarder.domain.Mp4AtomTagger
import com.vayunmathur.musichoarder.domain.OggOpusTagger
import com.vayunmathur.musichoarder.domain.PlannedLibraryPath
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Result of writing a tagged audio file into Android's `Music/` folder via MediaStore. */
data class SavedMediaFile(
    val contentUri: String,
    val relativePath: String,
    val fileName: String,
    val sizeBytes: Long,
)

/**
 * Atomic MediaStore writer, duplicate detector, square cover-art cropper, and post-download
 * lossless re-tagger targeting Android's `Music/` library so **MA Music** indexes tracks instantly.
 */
class MusicLibraryWriter(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext

    /**
     * Checks whether a file already exists in MediaStore at [planned] (`RELATIVE_PATH` +
     * `DISPLAY_NAME`). Returns its `content://` URI string if found, or null otherwise.
     */
    suspend fun findExistingUri(planned: PlannedLibraryPath): String? =
        withContext(ioDispatcher) {
            val resolver = appContext.contentResolver
            val projection = arrayOf(MediaStore.Audio.Media._ID)
            val selection =
                "${MediaStore.Audio.Media.RELATIVE_PATH} = ? AND ${MediaStore.Audio.Media.DISPLAY_NAME} = ?"
            val args = arrayOf(planned.relativePath, planned.fileName)
            runCatching {
                resolver
                    .query(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        projection,
                        selection,
                        args,
                        null,
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val id = cursor.getLong(0)
                            Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString()).toString()
                        } else {
                            null
                        }
                    }
            }.getOrNull()
        }

    /**
     * Writes [taggedBytes] atomically into Android's `Music/` folder via `MediaStore.Audio.Media`
     * using `IS_PENDING = 1` during write and flipping `IS_PENDING = 0` once flushed.
     */
    suspend fun saveAudioFile(
        taggedBytes: ByteArray,
        planned: PlannedLibraryPath,
        format: AudioFormat,
        tags: AudioTags,
    ): SavedMediaFile =
        withContext(ioDispatcher) {
            val resolver = appContext.contentResolver
            val values = buildInsertValues(planned, format, tags)
            val uri =
                resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("MediaStore failed to allocate audio entry for ${planned.fileName}")
            try {
                resolver.openOutputStream(uri, "w")?.use { out ->
                    out.write(taggedBytes)
                    out.flush()
                } ?: throw IOException("Unable to open MediaStore output stream for $uri")
                val publish =
                    ContentValues().apply {
                        put(MediaStore.Audio.Media.IS_PENDING, 0)
                        put(MediaStore.Audio.Media.SIZE, taggedBytes.size.toLong())
                    }
                resolver.update(uri, publish, null, null)
                SavedMediaFile(
                    contentUri = uri.toString(),
                    relativePath = planned.relativePath,
                    fileName = planned.fileName,
                    sizeBytes = taggedBytes.size.toLong(),
                )
            } catch (e: IOException) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        }

    /**
     * Re-tags an already saved MediaStore `.m4a` or `.opus` file losslessly in place after the
     * user edits tags in the inline Tag Editor.
     */
    suspend fun retagExistingFile(
        contentUriString: String,
        format: AudioFormat,
        tags: AudioTags,
    ): Boolean =
        withContext(ioDispatcher) {
            if (contentUriString.isBlank()) return@withContext false
            val uri = contentUriString.toUri()
            val resolver = appContext.contentResolver
            try {
                val existingBytes =
                    resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext false
                val (mergedTags, retagged) = retagContainerBytes(existingBytes, format, tags)
                resolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(retagged)
                    out.flush()
                } ?: return@withContext false
                updateMediaStoreColumns(uri, mergedTags, retagged.size.toLong())
                true
            } catch (e: IOException) {
                Log.error(TAG, "Failed to re-tag $contentUriString", e)
                false
            } catch (e: SecurityException) {
                Log.error(TAG, "Permission denied re-tagging $contentUriString", e)
                false
            } catch (e: IllegalArgumentException) {
                Log.error(TAG, "Malformed container re-tagging $contentUriString", e)
                false
            }
        }

    private fun retagContainerBytes(
        existingBytes: ByteArray,
        format: AudioFormat,
        tags: AudioTags,
    ): Pair<AudioTags, ByteArray> {
        val existingTags =
            when (format) {
                AudioFormat.M4A -> Mp4AtomTagger.readTags(existingBytes)
                AudioFormat.OPUS -> OggOpusTagger.readOggOpusTags(existingBytes)
            }
        val mergedTags =
            if (tags.coverArt == null && existingTags?.coverArt != null) {
                tags.copy(coverArt = existingTags.coverArt, coverMimeType = existingTags.coverMimeType)
            } else {
                tags
            }
        val retagged =
            when (format) {
                AudioFormat.M4A -> Mp4AtomTagger.tagMp4(existingBytes, mergedTags)
                AudioFormat.OPUS -> OggOpusTagger.retagOggOpus(existingBytes, mergedTags)
            }
        return mergedTags to retagged
    }

    /** Center-crops non-square artwork (`i.ytimg.com` 16:9 frames) to a square JPEG for album art. */
    fun processArtwork(
        rawBytes: ByteArray,
        needsSquareCrop: Boolean,
    ): ByteArray {
        if (!needsSquareCrop) return rawBytes
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return rawBytes
        return try {
            val side = minOf(decoded.width, decoded.height)
            if (side <= 0 || decoded.width == decoded.height) {
                rawBytes
            } else {
                val left = (decoded.width - side) / 2
                val top = (decoded.height - side) / 2
                val cropped = Bitmap.createBitmap(decoded, left, top, side, side)
                try {
                    val out = ByteArrayOutputStream()
                    cropped.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    out.toByteArray()
                } finally {
                    cropped.recycle()
                }
            }
        } finally {
            decoded.recycle()
        }
    }

    private fun buildInsertValues(
        planned: PlannedLibraryPath,
        format: AudioFormat,
        tags: AudioTags,
    ): ContentValues =
        ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, planned.fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, format.mimeType)
            put(MediaStore.Audio.Media.RELATIVE_PATH, planned.relativePath)
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
            if (tags.title.isNotBlank()) put(MediaStore.Audio.Media.TITLE, tags.title)
            if (tags.artist.isNotBlank()) put(MediaStore.Audio.Media.ARTIST, tags.artist)
            if (tags.album.isNotBlank()) put(MediaStore.Audio.Media.ALBUM, tags.album)
            if (tags.albumArtist.isNotBlank()) put(MediaStore.Audio.Media.ALBUM_ARTIST, tags.albumArtist)
            if (tags.trackNumber > 0) put(MediaStore.Audio.Media.TRACK, tags.trackNumber)
            tags.year.toIntOrNull()?.let { put(MediaStore.Audio.Media.YEAR, it) }
        }

    private fun updateMediaStoreColumns(
        uri: Uri,
        tags: AudioTags,
        newSize: Long,
    ) {
        val values =
            ContentValues().apply {
                put(MediaStore.Audio.Media.SIZE, newSize)
                if (tags.title.isNotBlank()) put(MediaStore.Audio.Media.TITLE, tags.title)
                if (tags.artist.isNotBlank()) put(MediaStore.Audio.Media.ARTIST, tags.artist)
                if (tags.album.isNotBlank()) put(MediaStore.Audio.Media.ALBUM, tags.album)
                if (tags.albumArtist.isNotBlank()) put(MediaStore.Audio.Media.ALBUM_ARTIST, tags.albumArtist)
                if (tags.trackNumber > 0) put(MediaStore.Audio.Media.TRACK, tags.trackNumber)
                tags.year.toIntOrNull()?.let { put(MediaStore.Audio.Media.YEAR, it) }
            }
        runCatching { appContext.contentResolver.update(uri, values, null, null) }
    }

    private companion object {
        const val TAG = "MusicLibraryWriter"
        const val JPEG_QUALITY = 92
    }
}
