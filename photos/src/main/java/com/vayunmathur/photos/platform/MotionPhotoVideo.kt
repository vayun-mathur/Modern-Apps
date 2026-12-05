package com.vayunmathur.photos.platform

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import com.vayunmathur.photos.domain.AvifMotionPhoto
import com.vayunmathur.photos.domain.MotionPhotoXmp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * Extracts the embedded MicroVideo clip from a motion photo into the
 * app cache, so the viewer can play it with the shared video player.
 *
 * Both containers carry the still first and the MP4 as a trailer, with
 * the GCamera XMP declaring the clip length counted back from EOF:
 * JPEG keeps that XMP in its Exif APP1, AVIF in its ISOBMFF XMP item
 * (parsed by [AvifMotionPhoto]). Results are cached per photo id under
 * `cacheDir/motion/` (skipped when already extracted); nothing here
 * touches the database or the sync pipeline. Returns null on any
 * failure — callers stay on the still and report it.
 */
object MotionPhotoVideo {

    /**
     * True when the photo declares an embedded MicroVideo clip. Opens
     * only the original bytes (mirrors SyncWorker.setExifData); any
     * failure reads as not-motion so the viewer just shows the still.
     */
    suspend fun isMotionPhoto(context: Context, photoUri: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val uri = MediaStore.setRequireOriginal(photoUri.toUri())
                val head = context.contentResolver.openInputStream(uri)?.use { readHead(it) } ?: return@runCatching false
                if (AvifMotionPhoto.isAvif(head)) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use {
                        it.readBytes()
                    } ?: return@runCatching false
                    AvifMotionPhoto.parse(bytes) != null
                } else {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        MotionPhotoXmp.parseMicroVideoOffset(
                            ExifInterface(stream).getAttribute(ExifInterface.TAG_XMP)
                        ) != null
                    } ?: false
                }
            }.getOrDefault(false)
        }

    suspend fun motionVideoFile(context: Context, photoUri: String, photoId: Long): File? =
        withContext(Dispatchers.IO) {
            runCatching {
                val uri = photoUri.toUri()
                val original = MediaStore.setRequireOriginal(uri)
                val dir = File(context.cacheDir, "motion").apply { mkdirs() }
                val out = File(dir, "$photoId.mp4")
                if (out.exists() && out.length() > 0) return@runCatching out

                val head = context.contentResolver.openInputStream(original)?.use { readHead(it) } ?: return@runCatching null

                // Copy to a temp file first so a cancelled run can't leave a
                // truncated .mp4 that the cache check above would trust.
                val tmp = File(dir, "$photoId.tmp")
                val written = if (AvifMotionPhoto.isAvif(head)) {
                    val bytes = context.contentResolver.openInputStream(original)?.use {
                        it.readBytes()
                    } ?: return@runCatching null
                    val video = AvifMotionPhoto.extractVideo(bytes)
                        ?: return@runCatching null
                    tmp.outputStream().use { it.write(video) }
                    true
                } else {
                    val offset = context.contentResolver.openInputStream(original)?.use { stream ->
                        MotionPhotoXmp.parseMicroVideoOffset(
                            ExifInterface(stream).getAttribute(ExifInterface.TAG_XMP)
                        )
                    } ?: return@runCatching null
                    // The declared value is the clip length from EOF; the
                    // file length converts it to an absolute start.
                    val total = contentLength(context, uri)
                    val start = MotionPhotoXmp.motionVideoStart(total, offset)
                        ?: return@runCatching null
                    context.contentResolver.openInputStream(original)?.use { stream ->
                        if (!skipFully(stream, start)) return@runCatching null
                        tmp.outputStream().use { outStream -> stream.copyTo(outStream) }
                    } ?: return@runCatching null
                    true
                }
                if (!written || tmp.length() == 0L || !tmp.renameTo(out)) {
                    tmp.delete()
                    return@runCatching null
                }
                out
            }.getOrNull()
        }

    /** Up to 16 header bytes, read without newer-API helpers. */
    private fun readHead(stream: InputStream): ByteArray {
        val buf = ByteArray(16)
        var read = 0
        while (read < buf.size) {
            val n = stream.read(buf, read, buf.size - read)
            if (n < 0) break
            read += n
        }
        return buf.copyOf(read)
    }

    private fun contentLength(context: Context, uri: Uri): Long {
        context.contentResolver.query(
            uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null
        )?.use { c -> if (c.moveToFirst()) return c.getLong(0) }
        return context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    }

    /**
     * Skips exactly [n] bytes. [InputStream.skip] may skip fewer than asked
     * (or zero at EOF), so loop; a single-byte read distinguishes a lazy
     * stream from a truncated one.
     */
    private fun skipFully(stream: InputStream, n: Long): Boolean {
        var remaining = n
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else if (stream.read() == -1) {
                return false
            } else {
                remaining--
            }
        }
        return true
    }
}
