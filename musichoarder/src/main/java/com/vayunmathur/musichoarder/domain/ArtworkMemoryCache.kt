package com.vayunmathur.musichoarder.domain

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Bounded in-memory LRU cache with single-flight request coalescing for album cover art bytes.
 *
 * When a 15-track album downloads concurrently, every track shares the same normalized artwork
 * URL; the first coroutine fetches and crops the image while the other 14 await the same
 * in-flight [CompletableDeferred] and reuse the cached bytes.
 */
class ArtworkMemoryCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val mutex = Mutex()
    private val lru = LinkedHashMap<String, ByteArray>(maxEntries, 0.75f, true)
    private val inFlight = HashMap<String, CompletableDeferred<ByteArray?>>()
    private var totalBytes: Long = 0L

    /** Returns cached bytes for [key] if present, or coalesces concurrent [fetcher] calls. */
    suspend fun getOrFetch(
        key: String,
        fetcher: suspend () -> ByteArray?,
    ): ByteArray? {
        if (key.isBlank()) return null
        val (hit, waiter, isOwner) = acquireOrStart(key)
        if (hit != null) return hit
        if (!isOwner) return waiter.await()

        return try {
            val fetched = fetcher()
            if (fetched != null && fetched.isNotEmpty()) {
                putLocked(key, fetched)
            }
            waiter.complete(fetched)
            fetched
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            waiter.cancel(e)
            throw e
        } catch (_: Exception) {
            waiter.complete(null)
            null
        } finally {
            mutex.withLock {
                if (inFlight[key] === waiter) {
                    inFlight.remove(key)
                }
            }
        }
    }

    /** Clears all cached entries. */
    suspend fun clear() {
        mutex.withLock {
            lru.clear()
            totalBytes = 0L
        }
    }

    /** Current number of cached cover entries. */
    suspend fun size(): Int = mutex.withLock { lru.size }

    private suspend fun acquireOrStart(key: String): Triple<ByteArray?, CompletableDeferred<ByteArray?>, Boolean> =
        mutex.withLock {
            val existing = lru[key]
            if (existing != null) {
                return@withLock Triple(existing, CompletableDeferred(existing), false)
            }
            val pending = inFlight[key]
            if (pending != null) {
                return@withLock Triple(null, pending, false)
            }
            val created = CompletableDeferred<ByteArray?>()
            inFlight[key] = created
            Triple(null, created, true)
        }

    private suspend fun putLocked(
        key: String,
        bytes: ByteArray,
    ) {
        if (bytes.size.toLong() > maxTotalBytes) return
        mutex.withLock {
            lru.remove(key)?.let { prev -> totalBytes -= prev.size.toLong() }
            lru[key] = bytes
            totalBytes += bytes.size.toLong()
            val iterator = lru.entries.iterator()
            while (iterator.hasNext() && (lru.size > maxEntries || totalBytes > maxTotalBytes)) {
                val eldest = iterator.next()
                totalBytes -= eldest.value.size.toLong()
                iterator.remove()
            }
        }
    }

    /** Default cache size limits (64 unique album covers / 32 MiB). */
    companion object {
        const val DEFAULT_MAX_ENTRIES = 64
        const val DEFAULT_MAX_TOTAL_BYTES = 32L * 1024L * 1024L
    }
}
