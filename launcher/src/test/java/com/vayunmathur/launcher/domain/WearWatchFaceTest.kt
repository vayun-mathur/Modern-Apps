package com.vayunmathur.launcher.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pins selected-face hint matching and face-home clock formatting. */
class WearWatchFaceTest {

    private val faces = listOf(
        WearWatchFace("com.example.faces", "com.example.faces.AnalogFace", "Analog", 11),
        WearWatchFace("com.example.faces", "com.example.faces.DigitalFace", "Digital", 12),
        WearWatchFace("com.other", "com.other.SoloFace", "Solo", 0),
    )

    @Test
    fun exactComponentHintWins() {
        assertEquals(
            "Digital",
            selectWearWatchFace(faces, "com.example.faces/com.example.faces.DigitalFace")?.label,
        )
    }

    @Test
    fun packageHintPicksFirstFaceOfPackage() {
        assertEquals("Analog", selectWearWatchFace(faces, "com.example.faces")?.label)
        assertEquals("Solo", selectWearWatchFace(faces, "com.other")?.label)
    }

    @Test
    fun classHintMatches() {
        assertEquals("Solo", selectWearWatchFace(faces, "com.other.SoloFace")?.label)
    }

    @Test
    fun noHintOrUnknownHintNeverGuesses() {
        assertNull(selectWearWatchFace(faces, null))
        assertNull(selectWearWatchFace(faces, ""))
        assertNull(selectWearWatchFace(faces, "com.missing/.Face"))
        assertNull(selectWearWatchFace(emptyList(), "com.other"))
    }

    @Test
    fun timeAndDateFormatting() {
        // 2026-12-06T19:02:42Z == 11:02 in America/Los_Angeles (PST).
        val millis = 1_796_583_762_000L
        assertEquals("11:02", wearFaceTimeText(millis, "America/Los_Angeles", false))
        assertEquals("11:02", wearFaceTimeText(millis, "America/Los_Angeles", true))
        assertEquals("19:02", wearFaceTimeText(millis, "UTC", true))
        assertEquals("Sun, Dec 6", wearFaceDateText(millis, "America/Los_Angeles"))
    }
}
