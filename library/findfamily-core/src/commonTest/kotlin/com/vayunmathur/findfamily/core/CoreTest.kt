package com.vayunmathur.findfamily.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class CoreTest {
    @Test fun base26RoundTrip() {
        for (id in listOf(0L, 1L, 25L, 26L, 123456789L, Long.MAX_VALUE / 2)) {
            assertEquals(id, Base26.decode(Base26.encode(id)))
        }
        assertNull(Base26.decode("123")); assertNull(Base26.decode(""))
    }
    @Test fun canonicalInviteLink() {
        assertEquals("https://maproj.org/ff/share#id=CD&k=abc", InviteLink.inviteLink(100L, "abc").replace(Regex("id=[A-Z]+"), "id=CD"))
        assertTrue(InviteLink.inviteLink(5L, null).startsWith("https://maproj.org/ff/share#id="))
    }
    @Test fun deepLinkParse() {
        val (id, fp) = InviteLink.parseDeepLink("findfamily", "add", "CD", "fp1")!!
        assertEquals(Base26.decode("CD"), id); assertEquals("fp1", fp)
        assertNull(InviteLink.parseDeepLink("findfamily", "other", "CD", null))
    }
    @Test fun unknownSourceNeverLive() {
        val w = LocationValueCompatible(userid = 1uL, coord = Coord.ZERO, speed = 0f, acc = 0f, timestamp = 0, battery = 0f, source = "FUTURE_KIND")
        assertEquals(LocationSource.UNKNOWN, w.sourceOrDefault())
        assertEquals(LocationSource.LIVE, w.copy(source = null).sourceOrDefault())
    }
    @Test fun pairAuthVerdicts() {
        assertEquals(PairAuth.InboundVerdict.ACCEPT_PIN, PairAuth.checkInbound(null, "x"))
        assertEquals(PairAuth.InboundVerdict.DROP_MISMATCH, PairAuth.checkInbound("x", "y"))
        assertEquals(PairAuth.InboundVerdict.ACCEPT_LEGACY, PairAuth.checkInbound(null, null))
    }
    @Test fun waypointHysteresis() {
        val wp = listOf(Triple(7L, Coord(0.0, 0.0), 100.0))
        assertEquals(7L, WaypointMembership.currentWaypointId(Coord(0.0, 0.0), null, wp))
        // ~111m north: outside 100m, inside 120m hysteresis when previously inside.
        assertEquals(7L, WaypointMembership.currentWaypointId(Coord(0.001, 0.0), 7L, wp))
        assertNull(WaypointMembership.currentWaypointId(Coord(0.001, 0.0), null, wp))
    }
    @Test fun noShowDue() {
        val t = Instant.fromEpochSeconds(1000)
        assertTrue(NoShowPolicy.isDue(t, 5.minutes, t + 5.minutes))
    }
}
