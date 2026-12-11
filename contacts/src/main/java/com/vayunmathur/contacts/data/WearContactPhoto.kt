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

    private const val INITIAL_JPEG_QUALITY = 85
    private const val MIN_JPEG_QUALITY = 35
    private const val JPEG_QUALITY_STEP = 15
    private const val MIN_SCALED_DIMENSION_PX = 16
    private const val GEOMETRIC_SHRINK_FACTOR = 0.75f

    fun encode(originalBase64: String?): String? {
        if (originalBase64.isNullOrBlank()) return null
        val originalBytes = runCatching { Base64.decode(originalBase64) }.getOrNull() ?: return null
        return encodeBytes(originalBytes)
    }

    internal fun encodeBytes(originalBytes: ByteArray): String? {
        if (originalBytes.isEmpty()) return null
        val bounds = decodeBounds(originalBytes) ?: return null
        val source = decodeSampled(originalBytes, bounds) ?: return null
        return try {
            encodeBitmap(source)
        } catch (_: OutOfMemoryError) {
            null
        } finally {
            if (!source.isRecycled) source.recycle()
        }
    }

    private fun decodeBounds(originalBytes: ByteArray): BitmapFactory.Options? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val ok = runCatching {
            BitmapFactory.decodeByteArray(originalBytes, 0, originalBytes.size, bounds)
        }.isSuccess
        return bounds.takeIf { ok && it.outWidth > 0 && it.outHeight > 0 }
    }

    private fun decodeSampled(originalBytes: ByteArray, bounds: BitmapFactory.Options): Bitmap? {
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(
                bounds.outWidth,
                bounds.outHeight,
                WearContactsProtocol.MAX_PHOTO_DIMENSION_PX,
            )
        }
        return runCatching {
            BitmapFactory.decodeByteArray(originalBytes, 0, originalBytes.size, decodeOptions)
        }.getOrNull()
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
            var quality = INITIAL_JPEG_QUALITY
            while (true) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val bytes = out.toByteArray()
                if (bytes.size <= WearContactsProtocol.MAX_PHOTO_BYTES) {
                    return Base64.encode(bytes)
                }
                if (quality > MIN_JPEG_QUALITY) {
                    quality -= JPEG_QUALITY_STEP
                    continue
                }
                // Still too large: shrink geometrically and retry at top quality.
                if (bitmap.width <= MIN_SCALED_DIMENSION_PX || bitmap.height <= MIN_SCALED_DIMENSION_PX) {
                    return null
                }
                val smaller = Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * GEOMETRIC_SHRINK_FACTOR).toInt().coerceAtLeast(1),
                    (bitmap.height * GEOMETRIC_SHRINK_FACTOR).toInt().coerceAtLeast(1),
                    true,
                )
                if (smaller !== bitmap && bitmap !== source && !bitmap.isRecycled) {
                    bitmap.recycle()
                }
                bitmap = smaller
                quality = INITIAL_JPEG_QUALITY
            }
        } finally {
            if (bitmap !== source && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }
}
