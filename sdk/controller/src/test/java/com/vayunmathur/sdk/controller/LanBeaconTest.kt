package com.vayunmathur.sdk.controller

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanBeaconTest {

    private fun beacon(
        playerCount: Int = 2,
        capacity: Int = 8,
        open: Boolean = true,
    ) = LanGameBeacon(
        hostId = "host-1",
        hostName = "Pixel 9",
        gameId = "kart",
        hostAddress = "192.168.1.20",
        port = 4321,
        playerCount = playerCount,
        capacity = capacity,
        track = "Sunset Oval",
        open = open,
    )

    @Test
    fun txtRoundTripCarriesEverythingNeededToJoin() {
        val original = beacon()
        val decoded = LanGameBeacon.fromTxtAttributes(
            attributes = original.toTxtAttributes(),
            hostAddress = "192.168.1.20",
            port = 4321,
            instanceName = "Pixel 9 (Game Host)",
        )
        assertEquals(original, decoded)
    }

    @Test
    fun decodeFallsBackToInstanceNameAndClosedWhenTxtMissing() {
        val decoded = LanGameBeacon.fromTxtAttributes(
            attributes = emptyMap(),
            hostAddress = "192.168.1.21",
            port = 5000,
            instanceName = "Bare (Game Host)",
        )
        val beacon = assertNotNull(decoded)
        assertEquals("Bare (Game Host)", beacon.hostId)
        assertEquals("Bare (Game Host)", beacon.hostName)
        assertEquals("", beacon.gameId)
        assertEquals(0, beacon.playerCount)
        assertEquals(0, beacon.capacity)
        assertEquals("", beacon.track)
        // A record that does not say it is open is not joinable: open is opt-in
        // on the wire so older coded hosts never look tappable by accident.
        assertFalse(beacon.open)
        assertFalse(beacon.joinable)
    }

    @Test
    fun decodeRejectsRecordsWithoutUsableEndpoint() {
        val attrs = beacon().toTxtAttributes()
        assertNull(
            LanGameBeacon.fromTxtAttributes(attrs, hostAddress = "", port = 4321, instanceName = "X"),
        )
        assertNull(
            LanGameBeacon.fromTxtAttributes(attrs, hostAddress = "192.168.1.20", port = 0, instanceName = "X"),
        )
    }

    @Test
    fun decodeToleratesGarbageNumbers() {
        val attrs = beacon().toTxtAttributes() + mapOf(
            LanGameBeacon.TXT_PLAYERS to "banana",
            LanGameBeacon.TXT_CAPACITY to "-3",
        )
        val decoded = assertNotNull(
            LanGameBeacon.fromTxtAttributes(attrs, "192.168.1.20", 4321, "Pixel 9 (Game Host)"),
        )
        assertEquals(0, decoded.playerCount)
        assertEquals(0, decoded.capacity)
    }

    @Test
    fun fullAndClosedGamesAreNotJoinable() {
        assertTrue(beacon(playerCount = 2).joinable)
        assertFalse(beacon(playerCount = 8, capacity = 8).joinable)
        assertTrue(beacon(playerCount = 8, capacity = 8).isFull)
        assertFalse(beacon(open = false).joinable)
        assertFalse(beacon(open = false).isFull)
    }

    // ---- Discovery expiry ----

    @Test
    fun trackerExpiresGamesWhoseBeaconsStop() {
        val tracker = LanBeaconTracker(ttlMs = 15_000L)
        tracker.observe(beacon(), nowMs = 1_000L)
        assertEquals(1, tracker.live(nowMs = 1_000L).size)
        assertEquals(1, tracker.live(nowMs = 15_999L).size)
        // Silent past the TTL: the game is gone from the list, not greyed out.
        assertTrue(tracker.live(nowMs = 16_001L).isEmpty())
    }

    @Test
    fun trackerReobservationRefreshesAndReplaces() {
        val tracker = LanBeaconTracker(ttlMs = 15_000L)
        tracker.observe(beacon(playerCount = 1), nowMs = 0L)
        tracker.observe(beacon(playerCount = 5), nowMs = 10_000L)
        val live = tracker.live(nowMs = 24_999L)
        assertEquals(1, live.size)
        assertEquals(5, live.single().playerCount)
        assertTrue(tracker.live(nowMs = 25_001L).isEmpty())
    }

    @Test
    fun trackerKeepsHostsSeparateAndForgetRemovesOne() {
        val tracker = LanBeaconTracker(ttlMs = 15_000L)
        tracker.observe(beacon(), nowMs = 0L)
        tracker.observe(beacon().copy(hostId = "host-2", hostName = "Pixel 8"), nowMs = 0L)
        assertEquals(listOf("host-1", "host-2"), tracker.live(nowMs = 0L).map { it.hostId }.sorted())
        tracker.forget("host-1")
        assertEquals(listOf("host-2"), tracker.live(nowMs = 0L).map { it.hostId })
        tracker.clear()
        assertTrue(tracker.live(nowMs = 0L).isEmpty())
    }
}
