package com.vayunmathur.communicate.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CallBlockingTest {
    @Test
    fun `legacy boolean migration covers all four combinations`() {
        assertEquals(
            CallBlockingMode.OFF,
            CallBlockingMode.fromLegacy(blockUnknown = false, blockHidden = false),
        )
        assertEquals(
            CallBlockingMode.BLOCK_HIDDEN,
            CallBlockingMode.fromLegacy(blockUnknown = false, blockHidden = true),
        )
        assertEquals(
            CallBlockingMode.BLOCK_NON_CONTACTS,
            CallBlockingMode.fromLegacy(blockUnknown = true, blockHidden = false),
        )
        assertEquals(
            CallBlockingMode.BLOCK_NON_CONTACTS,
            CallBlockingMode.fromLegacy(blockUnknown = true, blockHidden = true),
        )
    }

    @Test
    fun `persisted mode decoding handles valid and invalid strings`() {
        assertEquals(CallBlockingMode.OFF, CallBlockingMode.fromPersisted("OFF"))
        assertEquals(CallBlockingMode.BLOCK_HIDDEN, CallBlockingMode.fromPersisted("BLOCK_HIDDEN"))
        assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, CallBlockingMode.fromPersisted("BLOCK_NON_CONTACTS"))
        assertNull(CallBlockingMode.fromPersisted(null))
        assertNull(CallBlockingMode.fromPersisted(""))
        assertNull(CallBlockingMode.fromPersisted("UNKNOWN_MODE"))
    }

    @Test
    fun `quick settings tile toggle cycle remembers last active mode`() {
        // BLOCK_HIDDEN -> OFF -> BLOCK_HIDDEN
        val (afterOffFromHidden, savedHidden) =
            CallBlockingMode.toggle(CallBlockingMode.BLOCK_HIDDEN, CallBlockingMode.BLOCK_NON_CONTACTS)
        assertEquals(CallBlockingMode.OFF, afterOffFromHidden)
        assertEquals(CallBlockingMode.BLOCK_HIDDEN, savedHidden)

        val (restoredHidden, keptHidden) = CallBlockingMode.toggle(afterOffFromHidden, savedHidden)
        assertEquals(CallBlockingMode.BLOCK_HIDDEN, restoredHidden)
        assertEquals(CallBlockingMode.BLOCK_HIDDEN, keptHidden)

        // BLOCK_NON_CONTACTS -> OFF -> BLOCK_NON_CONTACTS
        val (afterOffFromNonContacts, savedNonContacts) =
            CallBlockingMode.toggle(CallBlockingMode.BLOCK_NON_CONTACTS, CallBlockingMode.BLOCK_HIDDEN)
        assertEquals(CallBlockingMode.OFF, afterOffFromNonContacts)
        assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, savedNonContacts)

        val (restoredNonContacts, keptNonContacts) =
            CallBlockingMode.toggle(afterOffFromNonContacts, savedNonContacts)
        assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, restoredNonContacts)
        assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, keptNonContacts)

        // Initial OFF (with no prior active mode) -> BLOCK_NON_CONTACTS
        val (fromInitialOff, savedInitial) =
            CallBlockingMode.toggle(CallBlockingMode.OFF, CallBlockingMode.OFF)
        assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, fromInitialOff)
        assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, savedInitial)
    }

    @Test
    fun `nothing is blocked when mode is off and blocklist is empty`() {
        val off = CallBlockingMode.OFF
        assertFalse(isCallBlocked(null, isSavedContact = false, off))
        assertFalse(isCallBlocked("", isSavedContact = false, off))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = false, off))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = true, off))
    }

    @Test
    fun `block hidden mode blocks only hidden callers`() {
        val hidden = CallBlockingMode.BLOCK_HIDDEN
        assertTrue(isCallBlocked(null, isSavedContact = false, hidden))
        assertTrue(isCallBlocked("", isSavedContact = false, hidden))
        assertTrue(isCallBlocked("   ", isSavedContact = false, hidden))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = false, hidden))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = true, hidden))
    }

    @Test
    fun `block non contacts mode blocks hidden and unsaved callers but allows saved contacts`() {
        val nonContacts = CallBlockingMode.BLOCK_NON_CONTACTS
        assertTrue(isCallBlocked(null, isSavedContact = false, nonContacts))
        assertTrue(isCallBlocked("", isSavedContact = false, nonContacts))
        assertTrue(isCallBlocked("   ", isSavedContact = false, nonContacts))
        assertTrue(isCallBlocked("+14155550102", isSavedContact = false, nonContacts))
        assertTrue(isCallBlocked("(415) 555-0102", isSavedContact = false, nonContacts))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = true, nonContacts))
    }

    @Test
    fun `peers without a dialable number are never blocked as unsaved numbers`() {
        val nonContacts = CallBlockingMode.BLOCK_NON_CONTACTS
        assertFalse(isCallBlocked("3f2c1d0e-8b7a-4c6d-9e5f-1a2b3c4d5e6f", isSavedContact = false, nonContacts))
        assertFalse(isCallBlocked("123456789012345@lid", isSavedContact = false, nonContacts))
        assertFalse(isCallBlocked("Anonymous", isSavedContact = false, nonContacts))
    }

    @Test
    fun `individually blocked numbers stay blocked across every mode`() {
        val blocked = setOf("+14155550102")
        CallBlockingMode.entries.forEach { mode ->
            assertTrue(isCallBlocked("+14155550102", isSavedContact = true, mode, blocked), "mode=$mode")
            assertTrue(isCallBlocked("(415) 555-0102", isSavedContact = true, mode, blocked), "mode=$mode")
            assertTrue(isCallBlocked("4155550102", isSavedContact = false, mode, blocked), "mode=$mode")
            assertFalse(isCallBlocked("+14155550103", isSavedContact = true, mode, blocked), "mode=$mode")
        }
        assertTrue(isNumberBlocked("+14155550102", blocked))
        // Hidden and non-dialable callers never match an individual number when mode is OFF.
        assertFalse(isCallBlocked(null, isSavedContact = false, CallBlockingMode.OFF, blocked))
        assertFalse(isNumberBlocked("3f2c1d0e-8b7a-4c6d-9e5f-1a2b3c4d5e6f", blocked))
    }

    @Test
    fun `a blocked caller gets a silent ring plan in every mode`() {
        RingerMode.entries.forEach { mode ->
            val conditions =
                RingConditions(
                    ringerMode = mode,
                    ringVolumeAudible = true,
                    vibrateWhenRinging = true,
                    callerAllowedByDnd = true,
                    otherCallLive = false,
                    callerBlocked = true,
                )
            assertTrue(ringPlan(conditions).isSilent, "blocked caller must not ring in $mode")
        }
        val waiting =
            RingConditions(
                ringerMode = RingerMode.Normal,
                ringVolumeAudible = true,
                vibrateWhenRinging = true,
                callerAllowedByDnd = true,
                otherCallLive = true,
                callerBlocked = true,
            )
        assertTrue(ringPlan(waiting).isSilent)
    }
}
