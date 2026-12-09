package com.vayunmathur.contacts.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import java.io.ByteArrayOutputStream
import kotlin.io.encoding.Base64

/**
 * Downscales a contact's stored photo (Base64 of the provider thumbnail)
 * into the bounded JPEG the wear snapshot carries. Returns null when the
 * input is absent/undecodable or cannot be made to fit the protocol caps,
 * so the watch degrades that contact to its letter avatar.
 */
object WearContactPhoto {

    fun encode(originalBase64: String?): String? {
        if (originalBase64.isNullOrBlank()) return null
        val originalBytes = runCatching { Base64.decode(originalBase64) }.getOrNull() ?: return null
        return encodeBytes(originalBytes)
    }

    internal fun encodeBytes(originalBytes: ByteArray): String? {
        if (originalBytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeByteArray(originalBytes, 0, originalBytes.size, bounds)
        } catch (_: OutOfMemoryError) {
            return null
        } catch (_: Throwable) {
            return null
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(
                bounds.outWidth,
                bounds.outHeight,
                WearContactsProtocol.MAX_PHOTO_DIMENSION_PX,
            )
        }
        val source = try {
            BitmapFactory.decodeByteArray(originalBytes, 0, originalBytes.size, decodeOptions)
        } catch (_: OutOfMemoryError) {
            return null
        } catch (_: Throwable) {
            return null
        } ?: return null
        return try {
            encodeBitmap(source)
        } catch (_: OutOfMemoryError) {
            null
        } finally {
            if (!source.isRecycled) source.recycle()
        }
    }

    internal fun computeInSampleSize(width: Int, height: Int, targetPx: Int): Int {
        if (width <= 0 || height <= 0 || targetPx <= 0) return 1
        var sampleSize = 1
        val longest = maxOf(width, height)
        while (longest / (sampleSize * 2) >= targetPx) {
            sampleSize *= 2
        }
        return sampleSize
    }

    private fun encodeBitmap(source: Bitmap): String? {
        var bitmap = source
        try {
            val longest = maxOf(bitmap.width, bitmap.height)
            if (longest > WearContactsProtocol.MAX_PHOTO_DIMENSION_PX) {
                val ratio = WearContactsProtocol.MAX_PHOTO_DIMENSION_PX.toFloat() / longest
                bitmap = Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * ratio).toInt().coerceAtLeast(1),
                    (bitmap.height * ratio).toInt().coerceAtLeast(1),
                    true,
                )
            }
            var quality = 85
            while (true) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val bytes = out.toByteArray()
                if (bytes.size <= WearContactsProtocol.MAX_PHOTO_BYTES) {
                    return Base64.encode(bytes)
                }
                if (quality > 35) {
                    quality -= 15
                    continue
                }
                // Still too large: shrink geometrically and retry at top quality.
                if (bitmap.width <= 16 || bitmap.height <= 16) {
                    return null
                }
                val smaller = Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * 0.75f).toInt().coerceAtLeast(1),
                    (bitmap.height * 0.75f).toInt().coerceAtLeast(1),
                    true,
                )
                if (smaller !== bitmap && bitmap !== source && !bitmap.isRecycled) {
                    bitmap.recycle()
                }
                bitmap = smaller
                quality = 85
            }
        } finally {
            if (bitmap !== source && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }
}
