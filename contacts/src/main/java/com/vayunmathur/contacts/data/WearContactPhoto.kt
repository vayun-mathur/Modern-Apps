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
        val bitmap = runCatching {
            BitmapFactory.decodeByteArray(originalBytes, 0, originalBytes.size)
        }.getOrNull() ?: return null
        return encodeBitmap(bitmap)
    }

    private fun encodeBitmap(source: Bitmap): String? {
        var bitmap = source
        var scaled = false
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest > WearContactsProtocol.MAX_PHOTO_DIMENSION_PX) {
            val ratio = WearContactsProtocol.MAX_PHOTO_DIMENSION_PX.toFloat() / longest
            bitmap = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true,
            )
            scaled = true
        }
        var quality = 85
        while (true) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            val bytes = out.toByteArray()
            if (bytes.size <= WearContactsProtocol.MAX_PHOTO_BYTES) {
                if (scaled && bitmap !== source) bitmap.recycle()
                return Base64.encode(bytes)
            }
            if (quality > 35) {
                quality -= 15
                continue
            }
            // Still too large: shrink geometrically and retry at top quality.
            if (bitmap.width <= 16 || bitmap.height <= 16) {
                if (bitmap !== source) bitmap.recycle()
                return null
            }
            val smaller = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * 0.75f).toInt().coerceAtLeast(1),
                (bitmap.height * 0.75f).toInt().coerceAtLeast(1),
                true,
            )
            if (bitmap !== source) bitmap.recycle()
            bitmap = smaller
            quality = 85
        }
    }
}
