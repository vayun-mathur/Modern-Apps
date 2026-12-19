package com.vayunmathur.watch.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.net.Uri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.mediacontrols.MediaArtworkPayload
import com.vayunmathur.library.wearlink.mediacontrols.WearMediaControlsProtocol
import com.vayunmathur.library.wearlink.mediacontrols.computeArtworkHash
import com.vayunmathur.library.wearlink.mediacontrols.encodeMediaArtwork
import java.io.ByteArrayOutputStream
import java.io.IOException

private const val ARTWORK_TAG = "MediaArtworkExtractor"
private const val CONTENT_SCHEME = "content"
private const val CONTENT_URI_PREFIX = "content://"
private const val MAX_ARTWORK_URI_CHARS = 2048
private const val SAMPLE_OVERSAMPLE_FACTOR = 2
private val JPEG_QUALITY_STEPS = intArrayOf(75, 55, 35)

/** Extracted, downscaled, and wire-encoded active-session artwork ready to publish over the conduit. */
internal data class ExtractedArtwork(
    val sessionId: String,
    val artworkHash: String,
    val wireBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ExtractedArtwork) return false
        return sessionId == other.sessionId &&
            artworkHash == other.artworkHash &&
            wireBytes.contentEquals(other.wireBytes)
    }

    override fun hashCode(): Int {
        var result = sessionId.hashCode()
        result = 31 * result + artworkHash.hashCode()
        result = 31 * result + wireBytes.contentHashCode()
        return result
    }
}

/**
 * Pure deduplicator ensuring album art bytes are only published to `/mediacontrols/artwork`
 * when `(activeSessionId, artworkHash)` actually changes (or on forced reconnect republish),
 * never on periodic playback-position or volume ticks.
 */
internal class ArtworkPublishDeduplicator {
    private var lastPublishedKey: Pair<String, String>? = null

    fun shouldPublish(
        sessionId: String,
        artworkHash: String,
        forceRepublish: Boolean = false,
    ): Boolean {
        val key = if (sessionId.isEmpty() || artworkHash.isEmpty()) "" to "" else sessionId to artworkHash
        if (!forceRepublish && key == lastPublishedKey) return false
        lastPublishedKey = key
        return true
    }

    fun reset() {
        lastPublishedKey = null
    }
}

/** Computes aspect-preserving scaled dimensions bounded by [maxDim] without upscaling. */
internal fun computeScaledDimensions(
    width: Int,
    height: Int,
    maxDim: Int = WearMediaControlsProtocol.MAX_ARTWORK_DIMENSION_PX,
): Pair<Int, Int> {
    if (width <= 0 || height <= 0 || maxDim <= 0) return 0 to 0
    val longest = maxOf(width, height)
    if (longest <= maxDim) return width to height
    val scale = maxDim.toFloat() / longest.toFloat()
    val targetW = (width * scale).toInt().coerceIn(1, maxDim)
    val targetH = (height * scale).toInt().coerceIn(1, maxDim)
    return targetW to targetH
}

/** Computes power-of-two `BitmapFactory.Options.inSampleSize` targeting [targetMaxDim] * 2. */
internal fun computeSampleSize(
    width: Int,
    height: Int,
    targetMaxDim: Int = WearMediaControlsProtocol.MAX_ARTWORK_DIMENSION_PX,
): Int {
    if (width <= 0 || height <= 0 || targetMaxDim <= 0) return 1
    var sample = 1
    val threshold = targetMaxDim * SAMPLE_OVERSAMPLE_FACTOR
    while (maxOf(width / (sample * 2), height / (sample * 2)) >= threshold) {
        sample *= 2
    }
    return sample
}

/** True only for local `content://` URIs; rejects network or file schemes to avoid network fetches. */
internal fun isAllowedArtworkUri(uriString: String?): Boolean {
    if (uriString.isNullOrBlank()) return false
    val trimmed = uriString.trim()
    if (trimmed.length > MAX_ARTWORK_URI_CHARS) return false
    if (!trimmed.startsWith(CONTENT_URI_PREFIX, ignoreCase = true)) return false
    return trimmed.none { it.isISOControl() }
}

/** Returns the first non-recycled inline bitmap on [metadata] in standard MediaMetadata priority order. */
internal fun extractInlineArtworkBitmap(metadata: MediaMetadata?): Bitmap? {
    if (metadata == null) return null
    val candidates =
        listOf(
            MediaMetadata.METADATA_KEY_ALBUM_ART,
            MediaMetadata.METADATA_KEY_ART,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON,
        )
    for (key in candidates) {
        val bitmap = runCatching { metadata.getBitmap(key) }.getOrNull()
        if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
            return bitmap
        }
    }
    return null
}

/** Returns the first allowed local `content://` artwork URI on [metadata], or null if none. */
internal fun extractArtworkUriString(metadata: MediaMetadata?): String? {
    if (metadata == null) return null
    val keys =
        listOf(
            MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
            MediaMetadata.METADATA_KEY_ART_URI,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
        )
    for (key in keys) {
        val value = runCatching { metadata.getString(key) }.getOrNull()?.trim()
        if (isAllowedArtworkUri(value)) return value
    }
    return null
}

/**
 * Extracts, downscales (<=128 px), JPEG-compresses (<=24 KB), hashes, and wire-encodes
 * album art for [sessionId] from [metadata], or returns null when no readable artwork exists.
 */
internal fun extractActiveArtwork(
    context: Context,
    sessionId: String,
    metadata: MediaMetadata?,
): ExtractedArtwork? {
    if (sessionId.isEmpty() || metadata == null) return null
    val inlineBitmap = extractInlineArtworkBitmap(metadata)
    val ownedBitmap =
        if (inlineBitmap == null) {
            extractArtworkUriString(metadata)?.let { decodeContentUriBitmap(context, it) }
        } else {
            null
        }
    val source = inlineBitmap ?: ownedBitmap ?: return null
    return try {
        val jpegBytes = encodeScaledJpeg(source) ?: return null
        val hash = computeArtworkHash(jpegBytes)
        val wireBytes = encodeMediaArtwork(MediaArtworkPayload(sessionId, hash, jpegBytes))
        if (wireBytes.isEmpty()) null else ExtractedArtwork(sessionId, hash, wireBytes)
    } finally {
        if (ownedBitmap != null && !ownedBitmap.isRecycled) {
            ownedBitmap.recycle()
        }
    }
}

private fun decodeContentUriBitmap(
    context: Context,
    uriString: String,
): Bitmap? {
    val uri = Uri.parse(uriString)
    if (!uri.scheme.equals(CONTENT_SCHEME, ignoreCase = true)) return null
    return try {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: return null
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null
        val decodeOpts =
            BitmapFactory.Options().apply {
                inSampleSize = computeSampleSize(boundsOpts.outWidth, boundsOpts.outHeight)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    } catch (e: SecurityException) {
        Log.debug(ARTWORK_TAG, "Artwork URI permission denied: ${e.message}")
        null
    } catch (e: IOException) {
        Log.debug(ARTWORK_TAG, "Artwork URI read failed: ${e.message}")
        null
    } catch (e: IllegalArgumentException) {
        Log.debug(ARTWORK_TAG, "Invalid artwork URI: ${e.message}")
        null
    }
}

private fun encodeScaledJpeg(source: Bitmap): ByteArray? {
    if (source.isRecycled) return null
    val (targetW, targetH) = computeScaledDimensions(source.width, source.height)
    if (targetW <= 0 || targetH <= 0) return null
    val scaled =
        if (targetW == source.width && targetH == source.height) {
            source
        } else {
            runCatching { Bitmap.createScaledBitmap(source, targetW, targetH, true) }.getOrNull() ?: return null
        }
    return try {
        val out = ByteArrayOutputStream()
        for (quality in JPEG_QUALITY_STEPS) {
            out.reset()
            if (scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                val bytes = out.toByteArray()
                if (bytes.size in 1..WearMediaControlsProtocol.MAX_ARTWORK_BYTES) {
                    return bytes
                }
            }
        }
        null
    } finally {
        if (scaled !== source && !scaled.isRecycled) {
            scaled.recycle()
        }
    }
}
