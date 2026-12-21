package com.vayunmathur.camera.data

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.vayunmathur.camera.domain.StillDimensionParser
import com.vayunmathur.camera.domain.StillDimensions
import com.vayunmathur.library.log.Log
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime
import java.io.File
import kotlin.time.Clock
import kotlin.time.Instant

/** Centralizes the DCIM/Camera MediaStore writes shared by photo, video and panorama capture. */
object MediaStoreSaver {
    private val FileStamp =
        LocalDateTime.Format {
            year()
            monthNumber()
            day()
            char('_')
            hour()
            minute()
            second()
        }

    // Millisecond suffix: two singles in the same second otherwise share IMG_<ts>.jpg
    // (burst adds its own suffix, singles don't), producing confusing duplicates.

    /** Nanos per milli; millisecond suffix keeps same-second singles unique. */
    private const val NANOS_PER_MILLI = 1_000_000

    fun timestamp(): String = timestamp(Clock.System.now().toEpochMilliseconds())

    /** Formats a capture epoch timestamp in milliseconds as `yyyyMMdd_HHmmss_SSS`. */
    fun timestamp(timestampMs: Long): String {
        val dt = Instant.fromEpochMilliseconds(timestampMs).toLocalDateTime(TimeZone.currentSystemDefault())
        return dt.format(FileStamp) + "_%03d".format(dt.nanosecond / NANOS_PER_MILLI)
    }

    fun imageValues(displayName: String): ContentValues = contentValues(displayName, "image/jpeg")

    fun imageValues(
        displayName: String,
        mimeType: String,
    ): ContentValues = contentValues(displayName, mimeType)

    /**
     * Image values carrying the still's true [dimensions] and optional capture
     * [dateTakenMs]. A dimension is written only when known-valid: an unknown/zero
     * dimension stays absent so MediaStore (and gallery readers trusting it) can
     * never record a 0x0 still from this insert.
     */
    fun imageValues(
        displayName: String,
        mimeType: String,
        dimensions: StillDimensions?,
        dateTakenMs: Long? = null,
    ): ContentValues =
        contentValues(displayName, mimeType).apply {
            if (dimensions?.isValid == true) {
                put(MediaStore.MediaColumns.WIDTH, dimensions.width)
                put(MediaStore.MediaColumns.HEIGHT, dimensions.height)
            }
            if (dateTakenMs != null && dateTakenMs > 0L) {
                put(MediaStore.Images.Media.DATE_TAKEN, dateTakenMs)
            }
        }

    fun videoValues(displayName: String): ContentValues = contentValues(displayName, "video/mp4")

    private fun contentValues(
        displayName: String,
        mimeType: String,
    ) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/Camera")
    }

    fun saveBitmap(
        resolver: ContentResolver,
        values: ContentValues,
        bitmap: Bitmap,
        quality: Int = 95,
    ): Uri? {
        // The bitmap is the actual image buffer: its dimensions are the
        // still's dimensions, recorded at insert (never 0).
        if (bitmap.width > 0 && bitmap.height > 0) {
            values.put(MediaStore.MediaColumns.WIDTH, bitmap.width)
            values.put(MediaStore.MediaColumns.HEIGHT, bitmap.height)
        }
        if (!values.containsKey(MediaStore.Images.Media.DATE_TAKEN)) {
            values.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        val ok =
            try {
                resolver.openOutputStream(uri)?.use { os ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, os)
                } ?: false
            } catch (e: java.io.FileNotFoundException) {
                Log.status("MediaStoreSaver", "saveBitmap write failed for $uri", e)
                false
            } catch (e: java.io.IOException) {
                Log.status("MediaStoreSaver", "saveBitmap write failed for $uri", e)
                false
            } catch (e: SecurityException) {
                Log.status("MediaStoreSaver", "saveBitmap write failed for $uri", e)
                false
            }
        // A failed write must not leave a 0-byte ghost row that becomes the gallery thumbnail.
        if (!ok) {
            try {
                resolver.delete(uri, null, null)
            } catch (e: SecurityException) {
                Log.debug("MediaStoreSaver", "Failed to delete incomplete bitmap row $uri", e)
            } catch (e: IllegalArgumentException) {
                Log.debug("MediaStoreSaver", "Failed to delete incomplete bitmap row $uri", e)
            }
            return null
        }
        return uri
    }

    /** Write pre-encoded JPEG [bytes] (e.g. with injected XMP) to the image store. */
    fun saveJpegBytes(
        resolver: ContentResolver,
        values: ContentValues,
        bytes: ByteArray,
    ): Uri? {
        // Derive dimensions from the actual encoded buffer (JPEG SOF /
        // AVIF ispe) before insert. Without this the row lands with no
        // WIDTH/HEIGHT and a scanner that cannot extract them from the
        // file (AVIF, or a Motion Photo's MP4 trailer) leaves it 0x0.
        // Unknown dimensions stay absent — 0 is never written.
        val dimensions =
            StillDimensions.firstValid(
                StillDimensionParser.forBytes(bytes),
                values.getAsInteger(MediaStore.MediaColumns.WIDTH)?.let { w ->
                    values.getAsInteger(MediaStore.MediaColumns.HEIGHT)?.let { h ->
                        StillDimensions(w, h)
                    }
                },
            )
        if (dimensions?.isValid == true) {
            values.put(MediaStore.MediaColumns.WIDTH, dimensions.width)
            values.put(MediaStore.MediaColumns.HEIGHT, dimensions.height)
        }
        values.put(MediaStore.MediaColumns.SIZE, bytes.size.toLong())
        if (!values.containsKey(MediaStore.Images.Media.DATE_TAKEN)) {
            values.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        val ok =
            try {
                resolver.openOutputStream(uri)?.use { os ->
                    os.write(bytes)
                    true
                } ?: false
            } catch (e: java.io.FileNotFoundException) {
                Log.status("MediaStoreSaver", "saveJpegBytes write failed for $uri", e)
                false
            } catch (e: java.io.IOException) {
                Log.status("MediaStoreSaver", "saveJpegBytes write failed for $uri", e)
                false
            } catch (e: SecurityException) {
                Log.status("MediaStoreSaver", "saveJpegBytes write failed for $uri", e)
                false
            }
        if (!ok) {
            try {
                resolver.delete(uri, null, null)
            } catch (e: SecurityException) {
                Log.debug("MediaStoreSaver", "Failed to delete incomplete JPEG row $uri", e)
            } catch (e: IllegalArgumentException) {
                Log.debug("MediaStoreSaver", "Failed to delete incomplete JPEG row $uri", e)
            }
            return null
        }
        return uri
    }

    /** Write a [bitmap] to a caller-supplied [dest] (e.g. a pre-created SAF document). */
    fun saveBitmapToUri(
        resolver: ContentResolver,
        dest: Uri,
        bitmap: Bitmap,
        quality: Int = 95,
    ): Uri? {
        val ok =
            try {
                resolver.openOutputStream(dest)?.use { os ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, os)
                } ?: false
            } catch (e: java.io.FileNotFoundException) {
                Log.status("MediaStoreSaver", "saveBitmapToUri failed for $dest", e)
                false
            } catch (e: java.io.IOException) {
                Log.status("MediaStoreSaver", "saveBitmapToUri failed for $dest", e)
                false
            } catch (e: SecurityException) {
                Log.status("MediaStoreSaver", "saveBitmapToUri failed for $dest", e)
                false
            }
        return if (ok) dest else null
    }

    /** Write pre-encoded JPEG [bytes] to a caller-supplied [dest]. */
    fun saveJpegBytesToUri(
        resolver: ContentResolver,
        dest: Uri,
        bytes: ByteArray,
    ): Uri? {
        val ok =
            try {
                resolver.openOutputStream(dest)?.use { os ->
                    os.write(bytes)
                    true
                } ?: false
            } catch (e: java.io.FileNotFoundException) {
                Log.status("MediaStoreSaver", "saveJpegBytesToUri failed for $dest", e)
                false
            } catch (e: java.io.IOException) {
                Log.status("MediaStoreSaver", "saveJpegBytesToUri failed for $dest", e)
                false
            } catch (e: SecurityException) {
                Log.status("MediaStoreSaver", "saveJpegBytesToUri failed for $dest", e)
                false
            }
        return if (ok) dest else null
    }

    /** Copy a staged [file] into a caller-supplied [dest] (e.g. EXTRA_OUTPUT or SAF video doc). */
    fun saveVideoFileToUri(
        resolver: ContentResolver,
        dest: Uri,
        file: File,
    ): Uri? {
        val ok =
            try {
                val stream =
                    runCatching { resolver.openOutputStream(dest, "wt") }.getOrNull()
                        ?: resolver.openOutputStream(dest)
                stream?.use { os ->
                    file.inputStream().use { input -> input.copyTo(os) }
                    true
                } ?: false
            } catch (e: java.io.FileNotFoundException) {
                Log.status("MediaStoreSaver", "saveVideoFileToUri failed for $dest", e)
                false
            } catch (e: java.io.IOException) {
                Log.status("MediaStoreSaver", "saveVideoFileToUri failed for $dest", e)
                false
            } catch (e: SecurityException) {
                Log.status("MediaStoreSaver", "saveVideoFileToUri failed for $dest", e)
                false
            }
        return if (ok) dest else null
    }

    fun saveVideoFile(
        resolver: ContentResolver,
        values: ContentValues,
        file: File,
    ): Uri? {
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        val ok =
            try {
                resolver.openOutputStream(uri)?.use { os ->
                    file.inputStream().use { input -> input.copyTo(os) }
                    true
                } ?: false
            } catch (e: java.io.FileNotFoundException) {
                Log.status("MediaStoreSaver", "saveVideoFile write failed for $uri", e)
                false
            } catch (e: java.io.IOException) {
                Log.status("MediaStoreSaver", "saveVideoFile write failed for $uri", e)
                false
            } catch (e: SecurityException) {
                Log.status("MediaStoreSaver", "saveVideoFile write failed for $uri", e)
                false
            }
        if (!ok) {
            try {
                resolver.delete(uri, null, null)
            } catch (e: SecurityException) {
                Log.debug("MediaStoreSaver", "Failed to delete incomplete video row $uri", e)
            } catch (e: IllegalArgumentException) {
                Log.debug("MediaStoreSaver", "Failed to delete incomplete video row $uri", e)
            }
            return null
        }
        return uri
    }
}
