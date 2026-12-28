package com.vayunmathur.auto.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import com.vayunmathur.auto.domain.CarAccentColors
import com.vayunmathur.auto.domain.CarArtworkPalette
import com.vayunmathur.library.log.Log
import kotlin.math.max

/**
 * Decodes and caches album/browse artwork from either raw bytes or local
 * `content://` / `android.resource://` URIs via [android.content.ContentResolver],
 * paired with a bounded in-memory LRU cache and dynamic [CarArtworkPalette] accent
 * extraction. Never performs network or HTTP fetches.
 */
object CarArtworkLoader {
    private const val TAG = "MaAuto.Artwork"
    private const val BITMAP_CACHE_MAX_KB = 8 * 1024 // 8 MiB bounded memory cap
    private const val ACCENT_CACHE_ENTRIES = 64
    private const val SAMPLE_PALETTE_PX = 24
    private const val MAX_URI_BYTES = 4 * 1024 * 1024 // 4 MiB safety cap per stream

    private val bitmapCache =
        object : LruCache<String, Bitmap>(BITMAP_CACHE_MAX_KB) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
        }

    private val accentCache = LruCache<String, CarAccentColors>(ACCENT_CACHE_ENTRIES)

    /** Returns true only for safe local Android URI schemes (`content`, `android.resource`). */
    internal fun isAllowedArtworkUriScheme(uriString: String?): Boolean {
        val raw = uriString?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val schemeEnd = raw.indexOf(':')
        if (schemeEnd <= 0) return false
        val scheme = raw.substring(0, schemeEnd).lowercase()
        return scheme == "content" || scheme == "android.resource"
    }

    /** Computes a power-of-two `BitmapFactory.Options.inSampleSize` capping both axes at [maxPx]. */
    internal fun computeSampleSize(
        width: Int,
        height: Int,
        maxPx: Int,
    ): Int {
        if (width <= 0 || height <= 0 || maxPx <= 0) return 1
        var sample = 1
        val longest = max(width, height)
        while (longest / (sample * 2) >= maxPx) {
            sample *= 2
        }
        return sample
    }

    /**
     * Decodes a scaled [Bitmap] from [artworkData] or local [artworkUri] (in that order),
     * backed by [bitmapCache]. Safe to call off the main thread; returns null on any
     * `SecurityException`, I/O error, or disallowed URI scheme.
     */
    fun decodeBitmap(
        context: Context,
        artworkData: ByteArray?,
        artworkUri: String?,
        maxDimensionPx: Int = 384,
    ): Bitmap? {
        val cacheKey = buildCacheKey(artworkData, artworkUri, maxDimensionPx) ?: return null
        bitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return cached
            bitmapCache.remove(cacheKey)
        }
        val decoded =
            if (artworkData != null && artworkData.isNotEmpty()) {
                decodeScaledBytes(artworkData, maxDimensionPx)
            } else if (isAllowedArtworkUriScheme(artworkUri)) {
                decodeScaledUri(context, artworkUri!!, maxDimensionPx)
            } else {
                null
            }
        if (decoded != null) {
            bitmapCache.put(cacheKey, decoded)
        }
        return decoded
    }

    /**
     * Extracts and caches [CarAccentColors] for [bitmap] using [CarArtworkPalette].
     * Returns [CarArtworkPalette.Default] when [bitmap] is null.
     */
    fun extractAccent(
        bitmap: Bitmap?,
        cacheKey: String?,
    ): CarAccentColors {
        if (bitmap == null || bitmap.isRecycled) return CarArtworkPalette.Default
        if (cacheKey != null) {
            accentCache.get(cacheKey)?.let { return it }
        }
        val colors =
            runCatching {
                val tiny = Bitmap.createScaledBitmap(bitmap, SAMPLE_PALETTE_PX, SAMPLE_PALETTE_PX, true)
                val pixels = IntArray(SAMPLE_PALETTE_PX * SAMPLE_PALETTE_PX)
                tiny.getPixels(pixels, 0, SAMPLE_PALETTE_PX, 0, 0, SAMPLE_PALETTE_PX, SAMPLE_PALETTE_PX)
                if (tiny !== bitmap) tiny.recycle()
                CarArtworkPalette.extract(pixels)
            }.getOrDefault(CarArtworkPalette.Default)
        if (cacheKey != null) {
            accentCache.put(cacheKey, colors)
        }
        return colors
    }

    /** Stable cache key for one artwork source + target size, or null when empty. */
    fun buildCacheKey(
        artworkData: ByteArray?,
        artworkUri: String?,
        maxDimensionPx: Int,
    ): String? =
        when {
            artworkData != null && artworkData.isNotEmpty() ->
                "bytes:${artworkData.size}:${artworkData.contentHashCode()}:$maxDimensionPx"
            !artworkUri.isNullOrBlank() -> "uri:$artworkUri:$maxDimensionPx"
            else -> null
        }

    private fun decodeScaledBytes(
        bytes: ByteArray,
        maxDimensionPx: Int,
    ): Bitmap? =
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts =
                BitmapFactory.Options().apply {
                    inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.onFailure { err ->
            Log.dev(TAG, "failed decoding artwork bytes: ${err.message}")
        }.getOrNull()

    private fun decodeScaledUri(
        context: Context,
        uriString: String,
        maxDimensionPx: Int,
    ): Bitmap? =
        runCatching {
            val uri = Uri.parse(uriString)
            val bytes =
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    readBounded(stream, MAX_URI_BYTES)
                } ?: return@runCatching null
            if (bytes.isEmpty()) return@runCatching null
            decodeScaledBytes(bytes, maxDimensionPx)
        }.onFailure { err ->
            // SecurityException / FileNotFoundException are expected when a 3rd-party
            // app revokes URI grants or omits a provider entry; fall back cleanly.
            Log.dev(TAG, "skipping artwork URI $uriString: ${err.javaClass.simpleName}")
        }.getOrNull()

    private fun readBounded(
        stream: java.io.InputStream,
        limitBytes: Int,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < limitBytes) {
            val read = stream.read(buf, 0, minOf(buf.size, limitBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }
}
