package com.vayunmathur.findfamily.service

import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.weartiles.TileLayout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FindFamilyTileServiceTest {
    private val now: Long = 1_700_000_000_000L

    @Test
    fun launchActivityTargetsExportedMainActivity() {
        assertEquals("com.vayunmathur.findfamily.MainActivity", FindFamilyTileService.LAUNCH_ACTIVITY_NAME)
    }

    @Test
    fun nearestPersonDistanceRenders() {
        // Self at (0,0); Alex ~400 m east (0.0036 deg lon at equator), Sam much farther.
        val snapshot = WearFindFamilySnapshot(
            generatedAtMillis = now,
            people = listOf(
                WearPerson(id = 1, name = "Me", latE7 = 0, lonE7 = 0, isSelf = true, updatedAtMillis = now),
                WearPerson(
                    id = 2,
                    name = "Alex",
                    latE7 = 0,
                    lonE7 = 36_000,
                    placeLabel = "Home",
                    updatedAtMillis = now - 60_000L,
                ),
                WearPerson(id = 3, name = "Sam", latE7 = 0, lonE7 = 1_000_000, updatedAtMillis = now - 120_000L),
            ),
        )
        val tile = findFamilyTileSnapshot(snapshot, now)
        assertTrue(tile.primary.startsWith("Alex · "), tile.primary)
        assertTrue(tile.primary.contains("m"), tile.primary)
        assertEquals("Home", tile.secondary)
        assertTrue(
            TileLayout.build(tile, "com.vayunmathur.findfamily", FindFamilyTileService.LAUNCH_ACTIVITY_NAME)
                .toString()
                .contains("Alex"),
        )
    }

    @Test
    fun staleFixSurfacesStaleLabel() {
        val twoHoursAgo = now - 2 * 3_600_000L
        val snapshot = WearFindFamilySnapshot(
            generatedAtMillis = now,
            people = listOf(
                WearPerson(id = 1, name = "Me", latE7 = 0, lonE7 = 0, isSelf = true, updatedAtMillis = now),
                WearPerson(
                    id = 2,
                    name = "Alex",
                    latE7 = 0,
                    lonE7 = 36_000,
                    placeLabel = "Home",
                    updatedAtMillis = twoHoursAgo,
                ),
            ),
        )
        val tile = findFamilyTileSnapshot(snapshot, now)
        assertTrue(tile.secondary.contains("Stale · 2h ago"), tile.secondary)
        assertTrue(now - twoHoursAgo > WearFindFamilyProtocol.STALE_AFTER_MS)
    }

    @Test
    fun selfOnlySnapshotDoesNotFallBackToSelf() {
        val snapshot = WearFindFamilySnapshot(
            generatedAtMillis = now,
            people = listOf(
                WearPerson(
                    id = 1,
                    name = "Me",
                    latE7 = 0,
                    lonE7 = 0,
                    placeLabel = "Home",
                    isSelf = true,
                    updatedAtMillis = now,
                ),
            ),
        )
        val tile = findFamilyTileSnapshot(snapshot, now)
        assertEquals("No family", tile.primary)
        assertFalse(tile.primary.contains("Me"))
    }

    @Test
    fun distanceJustBelowOneKmNeverRenders1000m() {
        // 0.00899 deg lon at equator ~= 999.64 m: wearFormatDistance truncates to 999 m instead of rounding to 1000 m.
        val snapshot = WearFindFamilySnapshot(
            generatedAtMillis = now,
            people = listOf(
                WearPerson(id = 1, name = "Me", latE7 = 0, lonE7 = 0, isSelf = true, updatedAtMillis = now),
                WearPerson(id = 2, name = "Alex", latE7 = 0, lonE7 = 89_900, updatedAtMillis = now),
            ),
        )
        val tile = findFamilyTileSnapshot(snapshot, now)
        assertEquals("Alex · 999 m", tile.primary)
    }

    @Test
    fun noFixesFallsBackToDash() {
        assertEquals("—", findFamilyTileSnapshot(WearFindFamilySnapshot(), now).primary)
    }
}
