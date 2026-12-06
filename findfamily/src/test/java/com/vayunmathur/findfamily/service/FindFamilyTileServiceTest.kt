package com.vayunmathur.findfamily.service

import com.vayunmathur.library.weartiles.TileLayout
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FindFamilyTileServiceTest {
    @Test
    fun nearestPersonDistanceRenders() {
        // Self at (0,0); Alex ~400 m east (0.0036 deg lon at equator), Sam much farther.
        val snapshot = WearFindFamilySnapshot(
            generatedAtMillis = 1L,
            people = listOf(
                WearPerson(id = 1, name = "Me", latE7 = 0, lonE7 = 0, isSelf = true, updatedAtMillis = 10L),
                WearPerson(id = 2, name = "Alex", latE7 = 0, lonE7 = 36_000, placeLabel = "Home", updatedAtMillis = 9L),
                WearPerson(id = 3, name = "Sam", latE7 = 0, lonE7 = 1_000_000, updatedAtMillis = 8L),
            ),
        )
        val tile = findFamilyTileSnapshot(snapshot)
        assertTrue(tile.primary.startsWith("Alex · "), tile.primary)
        assertTrue(tile.primary.contains("m"), tile.primary)
        assertEquals("Home", tile.secondary)
        assertTrue(TileLayout.build(tile, "com.vayunmathur.findfamily", "X").toString().contains("Alex"))
    }

    @Test
    fun noFixesFallsBackToDash() {
        assertEquals("—", findFamilyTileSnapshot(WearFindFamilySnapshot()).primary)
    }
}
