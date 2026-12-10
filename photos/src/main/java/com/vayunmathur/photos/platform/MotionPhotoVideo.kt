package com.vayunmathur.photos.platform

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import com.vayunmathur.photos.domain.AvifMotionPhoto
import com.vayunmathur.photos.domain.MotionPhotoXmp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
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

    private fun openOriginalOrFallback(context: Context, uri: Uri): InputStream? = try {
        context.contentResolver.openInputStream(MediaStore.setRequireOriginal(uri))
    } catch (_: SecurityException) {
        context.contentResolver.openInputStream(uri)
    } catch (_: UnsupportedOperationException) {
        context.contentResolver.openInputStream(uri)
    }

    /**
     * True when the photo declares an embedded MicroVideo clip. Opens
     * original bytes when permitted (falling back to the plain URI if
     * ACCESS_MEDIA_LOCATION is unavailable); any failure reads as
     * not-motion so the viewer just shows the still.
     */
    suspend fun isMotionPhoto(context: Context, photoUri: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val uri = photoUri.toUri()
                val head = openOriginalOrFallback(context, uri)?.use { readHead(it) } ?: return@withContext false
                if (AvifMotionPhoto.isAvif(head)) {
                    val bytes = openOriginalOrFallback(context, uri)?.use {
                        it.readBytes()
                    } ?: return@withContext false
                    AvifMotionPhoto.parse(bytes) != null
                } else {
                    openOriginalOrFallback(context, uri)?.use { stream ->
                        MotionPhotoXmp.parseMicroVideoOffset(
                            ExifInterface(stream).getAttribute(ExifInterface.TAG_XMP)
                        ) != null
                    } ?: false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
        }

    suspend fun motionVideoFile(context: Context, photoUri: String, photoId: Long): File? =
        withContext(Dispatchers.IO) {
            var tmp: File? = null
            try {
                val uri = photoUri.toUri()
                val dir = File(context.cacheDir, "motion").apply { mkdirs() }
                val out = File(dir, "$photoId.mp4")
                if (out.exists() && out.length() > 0) return@withContext out

                val head = openOriginalOrFallback(context, uri)?.use { readHead(it) } ?: return@withContext null

                // Write to a unique temp file so concurrent extractions cannot
                // corrupt each other and cancellation never leaves a truncated .mp4.
                val tempFile = File.createTempFile("motion_${photoId}_", ".tmp", dir)
                tmp = tempFile
                val written = if (AvifMotionPhoto.isAvif(head)) {
                    val bytes = openOriginalOrFallback(context, uri)?.use {
                        it.readBytes()
                    } ?: return@withContext null
                    val video = AvifMotionPhoto.extractVideo(bytes)
                        ?: return@withContext null
                    tempFile.outputStream().use { it.write(video) }
                    true
                } else {
                    val offset = openOriginalOrFallback(context, uri)?.use { stream ->
                        MotionPhotoXmp.parseMicroVideoOffset(
                            ExifInterface(stream).getAttribute(ExifInterface.TAG_XMP)
                        )
                    } ?: return@withContext null
                    // The declared value is the clip length from EOF; the
                    // file length converts it to an absolute start.
                    val total = contentLength(context, uri)
                    val start = MotionPhotoXmp.motionVideoStart(total, offset)
                        ?: return@withContext null
                    openOriginalOrFallback(context, uri)?.use { stream ->
                        if (!skipFully(stream, start)) return@withContext null
                        tempFile.outputStream().use { outStream -> stream.copyTo(outStream) }
                    } ?: return@withContext null
                    true
                }
                if (!written || tempFile.length() == 0L || !tempFile.renameTo(out)) {
                    return@withContext null
                }
                tmp = null
                out
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } finally {
                tmp?.delete()
            }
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
        )?.use { c ->
            if (c.moveToFirst()) {
                val size = c.getLong(0)
                if (size > 0L) return size
            }
        }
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
