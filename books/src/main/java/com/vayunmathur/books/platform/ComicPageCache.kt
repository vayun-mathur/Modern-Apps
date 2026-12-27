package com.vayunmathur.books.platform

import android.graphics.Bitmap
import android.util.LruCache

/**
 * Bounded in-memory LRU cache for downsampled CBZ comic pages and embedded EPUB illustrations.
 *
 * Caps resident bitmap bytes to 24 MiB so fast paging never triggers out-of-memory errors.
 */
class ComicPageCache(
    maxBytes: Int = DEFAULT_CACHE_BYTES,
) {
    private val cache =
        object : LruCache<String, Bitmap>(maxBytes) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ): Int = value.allocationByteCount.coerceAtLeast(1)
        }

    /** Returns the cached [Bitmap] for [key], or `null` on a miss. */
    fun get(key: String): Bitmap? = cache.get(key)

    /** Stores [bitmap] under [key]. */
    fun put(
        key: String,
        bitmap: Bitmap,
    ) {
        cache.put(key, bitmap)
    }

    /** Evicts all cached bitmaps. */
    fun clear() {
        cache.evictAll()
    }

    /** Cache size defaults. */
    companion object {
        private const val DEFAULT_CACHE_BYTES = 24 * 1024 * 1024
    }
}
