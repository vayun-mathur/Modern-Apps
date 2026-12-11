package com.vayunmathur.games.kart.domain

import com.vayunmathur.games.kart.platform.parseNativeStandings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanSanitizerTest {
    @Test
    fun sanitizeDisplayNameStripsControlBidiCollapsesWhitespaceAndCaps() {
        assertEquals(
            "Pixel 9",
            LanSanitizer.sanitizeDisplayName("  Pixel\u202E\t\n  9\u0000  ", fallback = "You"),
        )
        assertEquals("You", LanSanitizer.sanitizeDisplayName(" \u0007\u202E\n ", fallback = "You"))
        val longName = "A".repeat(80)
        assertEquals(
            LanSanitizer.MAX_DISPLAY_NAME_LENGTH,
            LanSanitizer.sanitizeDisplayName(longName, fallback = "You").length,
        )
    }

    @Test
    fun isValidRemoteSeatIdRejectsInjectionAiSpoofingAndOversizedIds() {
        assertTrue(LanSanitizer.isValidRemoteSeatId("phone-42"))
        assertTrue(LanSanitizer.isValidRemoteSeatId("local-1700000000"))
        assertFalse(LanSanitizer.isValidRemoteSeatId(""))
        assertFalse(LanSanitizer.isValidRemoteSeatId("   "))
        assertFalse(LanSanitizer.isValidRemoteSeatId(" padded"))
        assertFalse(LanSanitizer.isValidRemoteSeatId("ai-0"))
        assertFalse(LanSanitizer.isValidRemoteSeatId("p1,p2"))
        assertFalse(LanSanitizer.isValidRemoteSeatId("p1\"quote"))
        assertFalse(LanSanitizer.isValidRemoteSeatId("p1}inject"))
        assertFalse(LanSanitizer.isValidRemoteSeatId("p1\nnewline"))
        assertFalse(LanSanitizer.isValidRemoteSeatId("a".repeat(LanSanitizer.MAX_SEAT_ID_LENGTH + 1)))
    }

    @Test
    fun sanitizeSenderIdAndTrackNameEnforceBounds() {
        assertEquals("sender-1", LanSanitizer.sanitizeSenderId(" sender-1 "))
        assertNull(LanSanitizer.sanitizeSenderId("   "))
        assertNull(LanSanitizer.sanitizeSenderId("bad\u0000id"))
        assertNull(LanSanitizer.sanitizeSenderId("x".repeat(LanSanitizer.MAX_SENDER_ID_LENGTH + 1)))

        assertEquals(
            "Sunset Oval",
            LanSanitizer.sanitizeTrackName("\u202ESunset Oval\n", fallback = "Fallback"),
        )
        assertEquals("Fallback", LanSanitizer.sanitizeTrackName("   ", fallback = "Fallback"))
        assertEquals(
            LanSanitizer.MAX_TRACK_NAME_LENGTH,
            LanSanitizer.sanitizeTrackName("T".repeat(80), fallback = "Fallback").length,
        )
    }

    @Test
    fun parseNativeStandingsDropsMalformedAndNonFiniteRows() {
        val json =
            """[
            {"player":"p1","lap":1,"progress":0.75,"place":1},
            {"player":"bad_nan","lap":1,"progress":NaN,"place":2},
            {"player":"bad_inf","lap":1,"progress":Infinity,"place":3},
            {"player":"neg_lap","lap":-1,"progress":0.5,"place":4},
            {"player":"zero_place","lap":0,"progress":0.5,"place":0},
            {"player":"","lap":0,"progress":0.5,"place":5},
            {"player":"clamped","lap":2,"progress":1.9,"place":2}
            ]"""
        val rows = parseNativeStandings(json)
        assertEquals(2, rows.size)
        assertEquals("p1", rows[0].player)
        assertEquals(0.75f, rows[0].progress)
        assertEquals("clamped", rows[1].player)
        assertEquals(1f, rows[1].progress)
        assertTrue(parseNativeStandings("not json").isEmpty())
        assertTrue(parseNativeStandings("[]").isEmpty())
    }
}
