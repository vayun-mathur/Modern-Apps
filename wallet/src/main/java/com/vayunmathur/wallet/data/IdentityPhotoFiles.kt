package com.vayunmathur.wallet.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * App-private file store for front/back identity document photos under
 * `files/identity_photos/<uuid>.jpg`.
 *
 * Photos are re-encoded to bounded JPEG bytes (stripping EXIF metadata), never written
 * to MediaStore or shared gallery storage, and automatically deleted when documents are removed.
 */
class IdentityPhotoFiles(
    private val context: Context,
) {
    /** Resolves an existing app-private photo file by stored basename, or null if absent. */
    fun photoFile(fileName: String): File? {
        if (fileName.isBlank()) return null
        val file = File(photosDirFile(), File(fileName).name)
        return file.takeIf { it.isFile }
    }

    /**
     * Copies and re-encodes an image from [uri] into app-private `files/identity_photos/<uuid>.jpg`.
     * Returns the stored basename on success, or null on failure.
     */
    fun importPhoto(uri: Uri): String? {
        val rawBytes = readUriBytes(uri) ?: return null
        val bitmap = decodeDownscaled(rawBytes) ?: return null
        return try {
            val dir = photosDir()
            val name = "${UUID.randomUUID()}.jpg"
            val target = File(dir, name)
            val temp = File(dir, ".$name.tmp")
            FileOutputStream(temp).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            name
        } catch (e: IOException) {
            Log.status(TAG, "failed saving private identity photo", e)
            null
        } finally {
            bitmap.recycle()
        }
    }

    /** Deletes a single stored app-private photo by basename. */
    fun deletePhoto(fileName: String) {
        if (fileName.isBlank()) return
        try {
            val file = File(photosDirFile(), File(fileName).name)
            if (file.isFile && !file.delete()) {
                Log.status(TAG, "could not delete identity photo ${file.name}")
            }
        } catch (e: SecurityException) {
            Log.status(TAG, "security denial deleting identity photo", e)
        }
    }

    /** Removes all app-private photos attached to [document]. */
    fun deleteDocumentPhotos(document: IdentityDocument) {
        deletePhoto(document.frontPhotoFileName)
        deletePhoto(document.backPhotoFileName)
    }

    private fun photosDirFile(): File = File(context.filesDir, PHOTOS_DIR_NAME)

    private fun photosDir(): File = photosDirFile().apply { mkdirs() }

    private fun readUriBytes(uri: Uri): ByteArray? =
        try {
            context.contentResolver
                .openInputStream(uri)
                ?.use { stream ->
                    PkPassFiles.readBoundedBytes(stream, MAX_INPUT_PHOTO_BYTES)
                }?.takeIf { it.isNotEmpty() && it.size <= MAX_INPUT_PHOTO_BYTES }
        } catch (e: IOException) {
            Log.status(TAG, "failed reading identity photo URI", e)
            null
        } catch (e: SecurityException) {
            Log.status(TAG, "permission denied reading identity photo URI", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "invalid identity photo URI", e)
            null
        }

    private fun decodeDownscaled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > MAX_DIMENSION_PX || bounds.outHeight / sample > MAX_DIMENSION_PX) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private companion object {
        const val TAG = "IdentityPhotoFiles"
        const val PHOTOS_DIR_NAME = "identity_photos"
        const val MAX_INPUT_PHOTO_BYTES = 16 * 1024 * 1024
        const val MAX_DIMENSION_PX = 2048
        const val JPEG_QUALITY = 88
    }
}
