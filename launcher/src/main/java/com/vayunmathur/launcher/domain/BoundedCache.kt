package com.vayunmathur.launcher.domain

/**
 * A tiny thread-safe LRU memo with a hard entry bound.
 *
 * Pure Kotlin (no Android types) so the eviction policy is unit-testable; the TV art pipeline
 * stores decoded bitmaps in one of these per process. Access-ordered: a hit refreshes the
 * entry, and inserting past [maxEntries] evicts the least-recently-used entry first.
 */
class BoundedCache<K, V>(
    private val maxEntries: Int,
) {
    private val entries = LinkedHashMap<K, V>(16, 0.75f, true)

    @Synchronized
    fun get(key: K): V? = entries[key]

    @Synchronized
    fun put(
        key: K,
        value: V,
    ) {
        entries[key] = value
        while (entries.size > maxEntries) {
            entries.remove(entries.keys.first())
        }
    }

    @Synchronized
    fun remove(key: K) {
        entries.remove(key)
    }

    @Synchronized
    fun size(): Int = entries.size
}
