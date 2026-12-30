package com.vayunmathur.camera.platform

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.vayunmathur.library.log.Log
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

/** Maximum edge length (pixels) for the gallery preview button thumbnail. */
internal const val GALLERY_THUMBNAIL_SIDE_PX = 96

private const val CACHE_IMAGE_NAME = "last_capture_thumb.jpg"
private const val CACHE_KEY_NAME = "last_capture_thumb.uri"
private const val CACHE_TEMP_NAME = "last_capture_thumb.tmp"
private const val CACHE_JPEG_QUALITY = 85
private const val TAG = "GalleryThumbnailStore"

/** Result of probing whether a persisted or last-captured content [Uri] still resolves. */
internal enum class UriExistence {
    /** Provider confirmed the document or MediaStore row still exists. */
    EXISTS,

    /** Provider confirmed the document is missing, invalid, or permission was revoked. */
    MISSING,

    /** Existence could not be established (e.g. provider returned null or transient I/O error). */
    UNKNOWN,
}

/** Outcome of resolving the gallery button thumbnail for a [Uri]. */
internal sealed interface GalleryThumbnailResult {
    /** Thumbnail loaded from the 96x96 cache or decoded from the content provider. */
    data class Loaded(
        val bitmap: Bitmap,
    ) : GalleryThumbnailResult

    /** File still exists (or was not proven missing), but cannot be decoded as an image (e.g. SAF video). */
    data object Unreadable : GalleryThumbnailResult

    /** Underlying file no longer exists or lost permission; URI and cached thumbnail must be cleared. */
    data object Stale : GalleryThumbnailResult
}

/**
 * Crash-proof SAF/MediaStore gallery thumbnail loader with a privacy-safe 96x96 disk cache.
 *
 * Every [ContentResolver] call guards against [IllegalArgumentException] (thrown by Android's
 * `ExternalStorageProvider` wrapping `FileNotFoundException` when a SAF document's underlying file
 * was deleted outside the app, #1054), [FileNotFoundException], [IOException], and
 * [SecurityException].
 *
 * Privacy/freshness invariant: a cached 96x96 thumbnail is served ONLY after a lightweight
 * existence check confirms `uri` still exists; if the file disappeared, the cache is deleted
 * immediately and [GalleryThumbnailResult.Stale] is returned so a deleted photo is never shown.
 */
internal object GalleryThumbnailStore {
    private val cacheLock = Any()

    internal fun thumbFile(cacheDir: File): File = File(cacheDir, CACHE_IMAGE_NAME)

    internal fun keyFile(cacheDir: File): File = File(cacheDir, CACHE_KEY_NAME)

    /** Deletes any cached gallery thumbnail image and its sidecar URI key from [cacheDir]. */
    fun evictCache(cacheDir: File) {
        synchronized(cacheLock) {
            runCatching { keyFile(cacheDir).delete() }
            runCatching { thumbFile(cacheDir).delete() }
            runCatching { File(cacheDir, CACHE_TEMP_NAME).delete() }
        }
    }

    /**
     * Lightweight existence check for [uri] that avoids decoding image bytes.
     *
     * Queries `DISPLAY_NAME` first; if the provider returns a null cursor, falls back to opening
     * and immediately closing an asset file descriptor.
     */
    fun checkUriExistence(
        resolver: ContentResolver,
        uri: Uri,
    ): UriExistence {
        val queried = queryExistence(resolver, uri)
        if (queried != UriExistence.UNKNOWN) return queried
        return probeAssetFdExistence(resolver, uri)
    }

    /**
     * Resolves the gallery thumbnail for [uri], using the 96x96 disk cache in [cacheDir] only
     * after verifying [uri] still exists, and evicting stale cache files whenever [uri] is gone.
     */
    fun load(
        resolver: ContentResolver,
        cacheDir: File,
        uri: Uri,
    ): GalleryThumbnailResult {
        val existence = checkUriExistence(resolver, uri)
        if (existence == UriExistence.MISSING) {
            evictCache(cacheDir)
            return GalleryThumbnailResult.Stale
        }
        if (existence == UriExistence.EXISTS) {
            readCachedThumbnail(cacheDir, uri)?.let { return GalleryThumbnailResult.Loaded(it) }
        }
        return decodeFromProvider(resolver, cacheDir, uri)
    }

    /**
     * Decodes a subsampled 96x96 thumbnail from newly captured image [bytes] (applying EXIF
     * orientation) and writes it to [cacheDir] keyed to [uri]. Silent no-op if [bytes] cannot be
     * decoded by [BitmapFactory] (e.g. unsupported format).
     */
    fun cacheFromBytes(
        cacheDir: File,
        uri: Uri,
        bytes: ByteArray,
    ) {
        if (bytes.isEmpty()) return
        val decoded = decodeSubsampledBitmap(bytes, GALLERY_THUMBNAIL_SIDE_PX) ?: return
        val oriented = applyExifOrientationAndScale(decoded, bytes)
        try {
            writeCachedThumbnail(cacheDir, uri, oriented)
        } finally {
            if (oriented !== decoded && !oriented.isRecycled) oriented.recycle()
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    /** Writes a <=96x96 JPEG thumbnail of [bitmap] into [cacheDir] keyed strictly to [uri]. */
    fun writeCachedThumbnail(
        cacheDir: File,
        uri: Uri,
        bitmap: Bitmap,
    ) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return
        val scaled = scaleDownToThumbnail(bitmap, recycleSource = false)
        try {
            synchronized(cacheLock) {
                cacheDir.mkdirs()
                val tmp = File(cacheDir, CACHE_TEMP_NAME)
                val dest = thumbFile(cacheDir)
                val key = keyFile(cacheDir)
                // Remove old key first so an interrupted write never pairs new pixels with an old URI.
                key.delete()
                val compressed =
                    FileOutputStream(tmp).use { out ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, CACHE_JPEG_QUALITY, out)
                    }
                if (compressed && replaceFile(tmp, dest)) {
                    key.writeText(uri.toString())
                } else {
                    tmp.delete()
                    dest.delete()
                }
            }
        } catch (e: IOException) {
            Log.status(TAG, "Failed to write cached gallery thumbnail", e)
        } catch (e: SecurityException) {
            Log.status(TAG, "Failed to write cached gallery thumbnail", e)
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    /** Reads the cached thumbnail from [cacheDir] iff the sidecar key matches [uri] exactly. */
    internal fun readCachedThumbnail(
        cacheDir: File,
        uri: Uri,
    ): Bitmap? =
        synchronized(cacheLock) {
            val key = keyFile(cacheDir)
            val thumb = thumbFile(cacheDir)
            if (!key.isFile || !thumb.isFile) return@synchronized null
            val storedUri =
                try {
                    key.readText().trim()
                } catch (_: IOException) {
                    return@synchronized null
                }
            if (storedUri != uri.toString()) return@synchronized null
            BitmapFactory.decodeFile(thumb.absolutePath)
        }

    private fun queryExistence(
        resolver: ContentResolver,
        uri: Uri,
    ): UriExistence =
        try {
            val cursor = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            cursor?.use { c -> if (c.moveToFirst()) UriExistence.EXISTS else UriExistence.MISSING }
                ?: UriExistence.UNKNOWN
        } catch (e: FileNotFoundException) {
            Log.status(TAG, "Last-capture URI missing during query", e)
            UriExistence.MISSING
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Last-capture URI rejected during query", e)
            UriExistence.MISSING
        } catch (e: SecurityException) {
            Log.status(TAG, "Last-capture URI inaccessible during query", e)
            UriExistence.MISSING
        }

    private fun probeAssetFdExistence(
        resolver: ContentResolver,
        uri: Uri,
    ): UriExistence =
        try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { UriExistence.EXISTS }
                ?: UriExistence.UNKNOWN
        } catch (e: FileNotFoundException) {
            Log.status(TAG, "Last-capture URI missing during fd probe", e)
            UriExistence.MISSING
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Last-capture URI rejected during fd probe", e)
            UriExistence.MISSING
        } catch (e: SecurityException) {
            Log.status(TAG, "Last-capture URI inaccessible during fd probe", e)
            UriExistence.MISSING
        } catch (e: IOException) {
            Log.status(TAG, "Last-capture URI fd probe I/O error", e)
            UriExistence.UNKNOWN
        }

    private sealed interface ProviderThumbOutcome {
        data class Loaded(
            val bitmap: Bitmap,
        ) : ProviderThumbOutcome

        data object Missing : ProviderThumbOutcome

        data object FallbackToStream : ProviderThumbOutcome
    }

    private fun decodeFromProvider(
        resolver: ContentResolver,
        cacheDir: File,
        uri: Uri,
    ): GalleryThumbnailResult =
        when (val outcome = tryLoadProviderThumbnail(resolver, uri)) {
            is ProviderThumbOutcome.Loaded -> {
                val scaled = scaleDownToThumbnail(outcome.bitmap)
                writeCachedThumbnail(cacheDir, uri, scaled)
                GalleryThumbnailResult.Loaded(scaled)
            }
            ProviderThumbOutcome.Missing -> {
                evictCache(cacheDir)
                GalleryThumbnailResult.Stale
            }
            ProviderThumbOutcome.FallbackToStream -> decodeFromStream(resolver, cacheDir, uri)
        }

    private fun tryLoadProviderThumbnail(
        resolver: ContentResolver,
        uri: Uri,
    ): ProviderThumbOutcome =
        try {
            val bitmap: Bitmap? =
                resolver.loadThumbnail(
                    uri,
                    Size(GALLERY_THUMBNAIL_SIDE_PX, GALLERY_THUMBNAIL_SIDE_PX),
                    null,
                )
            if (bitmap != null) {
                ProviderThumbOutcome.Loaded(bitmap)
            } else {
                ProviderThumbOutcome.FallbackToStream
            }
        } catch (e: FileNotFoundException) {
            Log.status(TAG, "loadThumbnail: file missing", e)
            ProviderThumbOutcome.Missing
        } catch (e: IllegalArgumentException) {
            // Android's ExternalStorageProvider wraps FileNotFoundException in
            // IllegalArgumentException when a SAF document's underlying file was deleted (#1054).
            Log.status(TAG, "loadThumbnail: invalid or missing SAF URI", e)
            ProviderThumbOutcome.Missing
        } catch (e: SecurityException) {
            Log.status(TAG, "loadThumbnail: permission denied", e)
            ProviderThumbOutcome.Missing
        } catch (e: IOException) {
            // SAF document URIs may not support loadThumbnail — decode directly
            // without buffering whole files (videos can be gigabytes -> OOM).
            Log.status(TAG, "loadThumbnail failed; trying stream decode", e)
            ProviderThumbOutcome.FallbackToStream
        } catch (e: UnsupportedOperationException) {
            Log.status(TAG, "loadThumbnail unsupported; trying stream decode", e)
            ProviderThumbOutcome.FallbackToStream
        }

    private fun decodeFromStream(
        resolver: ContentResolver,
        cacheDir: File,
        uri: Uri,
    ): GalleryThumbnailResult {
        val mime =
            try {
                resolver.getType(uri)
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "getType rejected URI", e)
                evictCache(cacheDir)
                return GalleryThumbnailResult.Stale
            } catch (e: SecurityException) {
                Log.status(TAG, "getType permission denied", e)
                evictCache(cacheDir)
                return GalleryThumbnailResult.Stale
            }
        if (mime != null && !mime.startsWith("image/")) {
            return GalleryThumbnailResult.Unreadable
        }
        return try {
            val decoded = decodeSampledImageStream(resolver, uri) ?: return GalleryThumbnailResult.Unreadable
            val scaled = scaleDownToThumbnail(decoded)
            writeCachedThumbnail(cacheDir, uri, scaled)
            GalleryThumbnailResult.Loaded(scaled)
        } catch (e: FileNotFoundException) {
            Log.status(TAG, "Stream decode: file missing", e)
            evictCache(cacheDir)
            GalleryThumbnailResult.Stale
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Stream decode: invalid or missing SAF URI", e)
            evictCache(cacheDir)
            GalleryThumbnailResult.Stale
        } catch (e: SecurityException) {
            Log.status(TAG, "Stream decode: permission denied", e)
            evictCache(cacheDir)
            GalleryThumbnailResult.Stale
        } catch (e: IOException) {
            Log.status(TAG, "Failed to load gallery thumbnail", e)
            GalleryThumbnailResult.Unreadable
        }
    }

    private fun decodeSampledImageStream(
        resolver: ContentResolver,
        uri: Uri,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val openedForBounds =
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
                true
            } ?: false
        if (!openedForBounds || bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = sampleSizeFor(bounds.outWidth, bounds.outHeight, GALLERY_THUMBNAIL_SIDE_PX)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        }
    }

    private fun applyExifOrientationAndScale(
        decoded: Bitmap,
        bytes: ByteArray,
    ): Bitmap {
        val (rot, flipped) =
            try {
                val exif = ExifInterface(ByteArrayInputStream(bytes))
                exif.rotationDegrees to exif.isFlipped
            } catch (_: IOException) {
                0 to false
            }
        val maxDim = maxOf(decoded.width, decoded.height)
        val scale =
            if (maxDim > GALLERY_THUMBNAIL_SIDE_PX) {
                GALLERY_THUMBNAIL_SIDE_PX.toFloat() / maxDim.toFloat()
            } else {
                1f
            }
        if (rot == 0 && !flipped && scale >= 1f) return decoded
        val matrix =
            Matrix().apply {
                if (rot != 0) postRotate(rot.toFloat())
                if (flipped) postScale(-1f, 1f)
                if (scale < 1f) postScale(scale, scale)
            }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    }

    private fun scaleDownToThumbnail(
        src: Bitmap,
        recycleSource: Boolean = true,
    ): Bitmap {
        val maxDim = maxOf(src.width, src.height)
        if (maxDim <= GALLERY_THUMBNAIL_SIDE_PX || src.width <= 0 || src.height <= 0) return src
        val scale = GALLERY_THUMBNAIL_SIDE_PX.toFloat() / maxDim.toFloat()
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        if (recycleSource && scaled !== src) src.recycle()
        return scaled
    }

    private fun replaceFile(
        tmp: File,
        dest: File,
    ): Boolean {
        if (tmp.renameTo(dest)) return true
        return try {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun sampleSizeFor(
        width: Int,
        height: Int,
        maxSide: Int,
    ): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while ((width / sample) > maxSide * 2 || (height / sample) > maxSide * 2) sample *= 2
        return sample
    }
}
