package com.vayunmathur.files.platform

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val TAG_OPTIMIZE = "OptimizeSpace"
private const val SCAN_TIMEOUT_SECONDS = 10L

/**
 * "Optimize space" eligibility and metadata preservation for [OptimizeSpaceWorker].
 *
 * Photos become AVIF (the still-image form of AV1), videos become AV1 with Opus
 * audio, and standalone audio becomes Opus. A selection only qualifies when it is uniformly one kind:
 * mixing photos and videos, folders, zip entries or already-AVIF photos hides
 * the menu item entirely instead of half-applying to a mixed batch.
 */
enum class OptimizeKind { IMAGES, VIDEOS, AUDIO }

private val IMAGE_EXTENSIONS =
    setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif", "tif", "tiff")

private val AUDIO_EXTENSIONS =
    setOf("mp3", "m4a", "aac", "flac", "wav", "wave", "ogg", "oga", "mka", "amr", "awb", "wma", "aif", "aiff")

private val VIDEO_EXTENSIONS =
    setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "3gpp", "m4v", "ts", "mts", "m2ts")

internal fun File.isOptimizableImageFile(): Boolean = isFile && extension.lowercase(Locale.ROOT) in IMAGE_EXTENSIONS

internal fun File.isVideoFile(): Boolean = isFile && extension.lowercase(Locale.ROOT) in VIDEO_EXTENSIONS

internal fun File.isOptimizableAudioFile(): Boolean = isFile && extension.lowercase(Locale.ROOT) in AUDIO_EXTENSIONS

/** The single media kind [items] can be optimized as, or null when it cannot. */
internal fun optimizeKindForSelection(items: Collection<FileBrowserItem>): OptimizeKind? {
    if (items.isEmpty()) return null
    val files = items.map { it.realFile }
    if (files.any { it == null || it.isDirectory }) return null
    val real = files.filterNotNull()
    if (real.all { it.isOptimizableImageFile() }) return OptimizeKind.IMAGES
    if (real.all { it.isVideoFile() }) return OptimizeKind.VIDEOS
    if (real.all { it.isOptimizableAudioFile() }) return OptimizeKind.AUDIO
    return null
}

/** Dates that must survive optimization identically, on disk and in MediaStore. */
internal data class PreservedDates(
    val lastModifiedMillis: Long,
    val creationMillis: Long?,
    val dateAddedSeconds: Long?,
    val dateModifiedSeconds: Long?,
    val dateTakenMillis: Long?,
)

/** Snapshots filesystem + MediaStore dates for [file] before its original is deleted. */
internal fun capturePreservedDates(
    context: Context,
    file: File,
): PreservedDates {
    var creation: Long? = null
    try {
        val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        creation = attrs.creationTime()?.toMillis()?.takeIf { it > 0L }
    } catch (e: IOException) {
        Log.debug(TAG_OPTIMIZE, "creation time unreadable for ${file.name}", e)
    } catch (e: SecurityException) {
        Log.debug(TAG_OPTIMIZE, "creation time denied for ${file.name}", e)
    } catch (e: IllegalArgumentException) {
        Log.debug(TAG_OPTIMIZE, "creation time unsupported for ${file.name}", e)
    }
    var added: Long? = null
    var modified: Long? = null
    var taken: Long? = null
    try {
        val projection =
            arrayOf(
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.DATE_TAKEN,
            )
        context.contentResolver
            .query(
                MediaStore.Files.getContentUri("external"),
                projection,
                "${MediaStore.MediaColumns.DATA}=?",
                arrayOf(file.absolutePath),
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    added = cursor.getLong(0).takeIf { it > 0L }
                    modified = cursor.getLong(1).takeIf { it > 0L }
                    taken = cursor.getLong(2).takeIf { it > 0L }
                }
            }
    } catch (e: IllegalArgumentException) {
        Log.debug(TAG_OPTIMIZE, "MediaStore date query rejected for ${file.name}", e)
    } catch (e: SecurityException) {
        Log.debug(TAG_OPTIMIZE, "MediaStore date query denied for ${file.name}", e)
    }
    return PreservedDates(
        lastModifiedMillis = file.lastModified(),
        creationMillis = creation,
        dateAddedSeconds = added,
        dateModifiedSeconds = modified ?: (file.lastModified() / 1000L).takeIf { it > 0L },
        dateTakenMillis = taken,
    )
}

/** Applies the spoofed filesystem creation/modification times to [file]. Best effort per field. */
internal fun applyFileTimes(
    file: File,
    dates: PreservedDates,
) {
    if (dates.lastModifiedMillis > 0L) {
        runCatching { file.setLastModified(dates.lastModifiedMillis) }
        try {
            Files.setAttribute(
                file.toPath(),
                "basic:lastModifiedTime",
                FileTime.fromMillis(dates.lastModifiedMillis),
            )
        } catch (e: IOException) {
            Log.debug(TAG_OPTIMIZE, "lastModified attribute failed for ${file.name}", e)
        } catch (e: SecurityException) {
            Log.debug(TAG_OPTIMIZE, "lastModified attribute denied for ${file.name}", e)
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_OPTIMIZE, "lastModified attribute unsupported for ${file.name}", e)
        }
    }
    val creation = dates.creationMillis
    if (creation != null && creation > 0L) {
        try {
            Files.setAttribute(file.toPath(), "basic:creationTime", FileTime.fromMillis(creation))
        } catch (e: IOException) {
            Log.debug(TAG_OPTIMIZE, "creationTime attribute failed for ${file.name}", e)
        } catch (e: SecurityException) {
            Log.debug(TAG_OPTIMIZE, "creationTime attribute denied for ${file.name}", e)
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_OPTIMIZE, "creationTime attribute unsupported for ${file.name}", e)
        }
    }
}

private val EXIF_TAGS_TO_COPY =
    arrayOf(
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_SPECTRAL_SENSITIVITY,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_OECF,
        ExifInterface.TAG_EXIF_VERSION,
        ExifInterface.TAG_FLASHPIX_VERSION,
        ExifInterface.TAG_COLOR_SPACE,
        ExifInterface.TAG_GAMMA,
        ExifInterface.TAG_PIXEL_X_DIMENSION,
        ExifInterface.TAG_PIXEL_Y_DIMENSION,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_EXPOSURE_MODE,
        ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_LIGHT_SOURCE,
        ExifInterface.TAG_SCENE_CAPTURE_TYPE,
        ExifInterface.TAG_CONTRAST,
        ExifInterface.TAG_SATURATION,
        ExifInterface.TAG_SHARPNESS,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_IMAGE_DESCRIPTION,
        ExifInterface.TAG_IMAGE_UNIQUE_ID,
        ExifInterface.TAG_CAMERA_OWNER_NAME,
        ExifInterface.TAG_BODY_SERIAL_NUMBER,
        ExifInterface.TAG_LENS_MAKE,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_LENS_SERIAL_NUMBER,
        ExifInterface.TAG_GPS_VERSION_ID,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_SPEED,
        ExifInterface.TAG_GPS_SPEED_REF,
        ExifInterface.TAG_GPS_TRACK,
        ExifInterface.TAG_GPS_TRACK_REF,
        ExifInterface.TAG_GPS_IMG_DIRECTION,
        ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_GPS_AREA_INFORMATION,
        ExifInterface.TAG_XMP,
    )

/**
 * Copies EXIF-style metadata from [source] into [dest], resetting orientation
 * (already baked in). Used for photos, videos and audio alike: every tag the
 * destination format can carry is preserved.
 */
internal fun copyMediaExif(
    source: File,
    dest: File,
) {
    try {
        val from = ExifInterface(source)
        val to = ExifInterface(dest)
        var copied = false
        for (tag in EXIF_TAGS_TO_COPY) {
            val value = from.getAttribute(tag)
            if (value != null) {
                to.setAttribute(tag, value)
                copied = true
            }
        }
        // Lat/long in rational form is not carried by getAttribute above on every source.
        val latLong = FloatArray(2)
        @Suppress("DEPRECATION")
        if (from.getLatLong(latLong)) {
            to.setLatLong(latLong[0].toDouble(), latLong[1].toDouble())
            copied = true
        }
        try {
            from.getAttribute(ExifInterface.TAG_GPS_ALTITUDE)?.let {
                // Altitude rational already copied via tag list; nothing extra needed.
            }
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_OPTIMIZE, "altitude copy skipped", e)
        }
        if (copied) {
            // Decoding baked any rotation into the pixels, so the copy must not rotate again.
            to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            // Dimensions must describe the encoded AVIF, not the source file.
            to.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, from.getAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION))
            to.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, from.getAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION))
            to.saveAttributes()
        }
    } catch (e: IOException) {
        Log.debug(TAG_OPTIMIZE, "EXIF copy failed for ${source.name}", e)
    } catch (e: IllegalArgumentException) {
        Log.debug(TAG_OPTIMIZE, "EXIF copy rejected for ${source.name}", e)
    } catch (e: SecurityException) {
        Log.debug(TAG_OPTIMIZE, "EXIF copy denied for ${source.name}", e)
    }
}

/**
 * Scans [file] into MediaStore, then spoofs its DATE_ADDED / DATE_MODIFIED / DATE_TAKEN
 * back to the original's values so galleries and sort-by-date see no change.
 */
internal fun restoreMediaStoreDates(
    context: Context,
    file: File,
    dates: PreservedDates,
) {
    val latch = CountDownLatch(1)
    try {
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null) { _, _ -> latch.countDown() }
        latch.await(SCAN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        Log.debug(TAG_OPTIMIZE, "MediaStore scan interrupted for ${file.name}", e)
    } catch (e: SecurityException) {
        Log.debug(TAG_OPTIMIZE, "MediaStore scan denied for ${file.name}", e)
    } catch (e: IllegalArgumentException) {
        Log.debug(TAG_OPTIMIZE, "MediaStore scan rejected for ${file.name}", e)
    }
    val values = ContentValues()
    dates.dateAddedSeconds?.let { values.put(MediaStore.MediaColumns.DATE_ADDED, it) }
    dates.dateModifiedSeconds?.let { values.put(MediaStore.MediaColumns.DATE_MODIFIED, it) }
    dates.dateTakenMillis?.let { values.put(MediaStore.MediaColumns.DATE_TAKEN, it) }
    if (values.size() == 0) return
    try {
        context.contentResolver.update(
            MediaStore.Files.getContentUri("external"),
            values,
            "${MediaStore.MediaColumns.DATA}=?",
            arrayOf(file.absolutePath),
        )
    } catch (e: IllegalArgumentException) {
        Log.debug(TAG_OPTIMIZE, "MediaStore date restore rejected for ${file.name}", e)
    } catch (e: SecurityException) {
        Log.debug(TAG_OPTIMIZE, "MediaStore date restore denied for ${file.name}", e)
    }
}

/** Removes any stale MediaStore row for a deleted original so no ghost entry remains. */
internal fun deleteMediaStoreRow(
    context: Context,
    file: File,
) {
    try {
        context.contentResolver.delete(
            MediaStore.Files.getContentUri("external"),
            "${MediaStore.MediaColumns.DATA}=?",
            arrayOf(file.absolutePath),
        )
    } catch (e: IllegalArgumentException) {
        Log.debug(TAG_OPTIMIZE, "MediaStore row delete rejected for ${file.name}", e)
    } catch (e: SecurityException) {
        Log.debug(TAG_OPTIMIZE, "MediaStore row delete denied for ${file.name}", e)
    }
}
