package com.vayunmathur.maps.data

import com.vayunmathur.library.wearlink.maps.WearMapSnapshot
import com.vayunmathur.library.wearlink.maps.WearPosition
import com.vayunmathur.library.wearlink.maps.WearRouteState
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearMapsStoreTest {

    @Test
    fun `atomic persist reloads cleanly and leaves no temp files`() {
        val dir = Files.createTempDirectory("wear-maps-store-test").toFile()
        try {
            var callbacks = 0
            val store = WearMapsStore(dir) { callbacks++ }
            val snap = WearMapSnapshot(generatedAtMillis = 10_000L, centerLatE7 = 370_000_000, centerLonE7 = -1_220_000_000)
            val route = WearRouteState(active = true, destinationName = "Work", generatedAtMillis = 20_000L)
            val pos = WearPosition(latE7 = 370_000_100, lonE7 = -1_220_000_100, bearingDeg = 45, atMillis = 30_000L)

            store.setSnapshot(snap)
            store.setRoute(route)
            store.setPosition(pos)

            assertEquals(2, callbacks, "snapshot and route updates publish watch state")
            val leftoverTmp = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertTrue(leftoverTmp.isEmpty(), "unexpected temp files: $leftoverTmp")

            val reloaded = WearMapsStore(dir)
            assertEquals(snap, reloaded.snapshot.value)
            assertEquals(route, reloaded.route.value)
            assertEquals(pos, reloaded.position.value)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `older snapshots routes clears and positions are rejected monotonically`() {
        val dir = Files.createTempDirectory("wear-maps-store-mono-test").toFile()
        try {
            var callbacks = 0
            val store = WearMapsStore(dir) { callbacks++ }

            val newerSnap = WearMapSnapshot(generatedAtMillis = 50_000L, centerLatE7 = 100)
            val olderSnap = WearMapSnapshot(generatedAtMillis = 40_000L, centerLatE7 = 999)
            store.setSnapshot(newerSnap)
            store.setSnapshot(olderSnap)
            assertEquals(newerSnap, store.snapshot.value)
            assertEquals(1, callbacks, "rejected older snapshot must not trigger watch state publish")

            val activeRoute = WearRouteState(active = true, destinationName = "Home", generatedAtMillis = 60_000L)
            val staleClear = WearRouteState(active = false, generatedAtMillis = 55_000L)
            store.setRoute(activeRoute)
            store.setRoute(staleClear)
            assertNotNull(store.route.value, "stale clear older than active route must be ignored")
            assertEquals(activeRoute, store.route.value)

            val freshClear = WearRouteState(active = false, generatedAtMillis = 70_000L)
            val lateOldActive = WearRouteState(active = true, destinationName = "Zombie", generatedAtMillis = 65_000L)
            store.setRoute(freshClear)
            assertNull(store.route.value)
            store.setRoute(lateOldActive)
            assertNull(store.route.value, "stale active route older than clear must not resurrect overlay")

            val newerPos = WearPosition(latE7 = 1, lonE7 = 2, bearingDeg = 10, atMillis = 80_000L)
            val olderPos = WearPosition(latE7 = 9, lonE7 = 9, bearingDeg = 90, atMillis = 79_000L)
            store.setPosition(newerPos)
            store.setPosition(olderPos)
            assertEquals(newerPos, store.position.value)
        } finally {
            dir.deleteRecursively()
        }
    }
}
