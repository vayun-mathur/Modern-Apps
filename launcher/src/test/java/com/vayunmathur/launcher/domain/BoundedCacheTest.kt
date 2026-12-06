package com.vayunmathur.launcher.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BoundedCacheTest {
    @Test
    fun putThenGetReturnsValue() {
        val cache = BoundedCache<String, Int>(maxEntries = 2)
        cache.put("a", 1)
        assertEquals(1, cache.get("a"))
        assertNull(cache.get("missing"))
    }

    @Test
    fun evictsLeastRecentlyUsedPastBound() {
        val cache = BoundedCache<String, Int>(maxEntries = 2)
        cache.put("a", 1)
        cache.put("b", 2)
        // Touch "a" so "b" becomes the least recently used.
        assertEquals(1, cache.get("a"))
        cache.put("c", 3)
        assertNull(cache.get("b"))
        assertEquals(1, cache.get("a"))
        assertEquals(3, cache.get("c"))
        assertEquals(2, cache.size())
    }

    @Test
    fun overwriteDoesNotGrowOrEvict() {
        val cache = BoundedCache<String, Int>(maxEntries = 2)
        cache.put("a", 1)
        cache.put("b", 2)
        cache.put("a", 10)
        assertEquals(2, cache.size())
        assertEquals(10, cache.get("a"))
        assertEquals(2, cache.get("b"))
    }

    @Test
    fun versionedKeysKeepGenerationsSeparate() {
        // The raster memo keys on package:versionCode:kind, so an app update (new
        // versionCode) must miss the old generation rather than serving its art.
        val cache = BoundedCache<String, String>(maxEntries = 4)
        cache.put("com.example.app:1:banner", "v1-art")
        assertNull(cache.get("com.example.app:2:banner"))
        cache.put("com.example.app:2:banner", "v2-art")
        assertEquals("v2-art", cache.get("com.example.app:2:banner"))
    }
}
