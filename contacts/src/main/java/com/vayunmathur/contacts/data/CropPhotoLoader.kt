package com.vayunmathur.contacts.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.vayunmathur.library.log.Log
import java.io.IOException

private const val TAG = "CropPhotoLoader"
private const val MAX_DECODE_SIDE_PX = 2048
private const val FALLBACK_SAMPLE_SIZE = 2

/**
 * Decodes [uri] downsampled to at most [MAX_DECODE_SIDE_PX] on its longest side so large
 * camera photos stay well below Canvas's bitmap size limit while preserving quality for the
 * 1024x1024 cropped output.
 */
internal fun decodePhotoForCrop(context: Context, uri: Uri): Bitmap? {
    val sampleSize = computeSampleSize(context, uri)
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val sampled = decodeStreamSafely(context, uri, decodeOpts)
    if (sampled != null || sampleSize == 1) return sampled
    return decodeStreamSafely(context, uri, null)
}

private fun computeSampleSize(context: Context, uri: Uri): Int {
    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    decodeStreamSafely(context, uri, boundsOpts)
    val outW = boundsOpts.outWidth
    val outH = boundsOpts.outHeight
    if (outW <= 0 || outH <= 0) return FALLBACK_SAMPLE_SIZE
    val maxDim = maxOf(outW, outH)
    var sampleSize = 1
    while (maxDim / sampleSize > MAX_DECODE_SIDE_PX) {
        sampleSize *= 2
    }
    return sampleSize
}

private fun decodeStreamSafely(
    context: Context,
    uri: Uri,
    options: BitmapFactory.Options?,
): Bitmap? = try {
    context.contentResolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, options)
    }
} catch (e: IOException) {
    Log.status(TAG, "Photo stream I/O failed for $uri", e)
    null
} catch (e: SecurityException) {
    Log.status(TAG, "Photo stream permission denied for $uri", e)
    null
} catch (e: IllegalArgumentException) {
    Log.status(TAG, "Invalid photo URI or decode options for $uri", e)
    null
} catch (e: OutOfMemoryError) {
    Log.error(TAG, "Out of memory decoding photo $uri", e)
    null
}
