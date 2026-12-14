package com.vayunmathur.communicate.domain

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CallBlockingTest {
    @Test
    fun `nothing is blocked by default`() {
        val off = CallBlockingSettings()
        assertFalse(isCallBlocked(null, isSavedContact = false, off))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = false, off))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = true, off))
    }

    @Test
    fun `hidden numbers are blocked only when the hidden option is on`() {
        val on = CallBlockingSettings(blockHiddenNumbers = true)
        assertTrue(isCallBlocked(null, isSavedContact = false, on))
        assertTrue(isCallBlocked("", isSavedContact = false, on))
        assertTrue(isCallBlocked("   ", isSavedContact = false, on))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = false, on))
    }

    @Test
    fun `unsaved numbers are blocked only when the unsaved option is on`() {
        val on = CallBlockingSettings(blockUnsavedNumbers = true)
        assertTrue(isCallBlocked("+14155550102", isSavedContact = false, on))
        assertTrue(isCallBlocked("(415) 555-0102", isSavedContact = false, on))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = true, on))
        // A hidden caller is not an unsaved number.
        assertFalse(isCallBlocked(null, isSavedContact = false, on))
    }

    @Test
    fun `peers without a dialable number are never unsaved numbers`() {
        val on = CallBlockingSettings(blockUnsavedNumbers = true)
        assertFalse(isCallBlocked("3f2c1d0e-8b7a-4c6d-9e5f-1a2b3c4d5e6f", isSavedContact = false, on))
        assertFalse(isCallBlocked("123456789012345@lid", isSavedContact = false, on))
        assertFalse(isCallBlocked("Anonymous", isSavedContact = false, on))
    }

    @Test
    fun `both options together block hidden and unsaved but not saved`() {
        val on = CallBlockingSettings(blockHiddenNumbers = true, blockUnsavedNumbers = true)
        assertTrue(isCallBlocked(null, isSavedContact = false, on))
        assertTrue(isCallBlocked("+14155550102", isSavedContact = false, on))
        assertFalse(isCallBlocked("+14155550102", isSavedContact = true, on))
    }

    @Test
    fun `individually blocked numbers match across formats and country codes`() {
        val blocked = setOf("+14155550102")
        assertTrue(isCallBlocked("+14155550102", isSavedContact = true, CallBlockingSettings(), blocked))
        assertTrue(isCallBlocked("(415) 555-0102", isSavedContact = true, CallBlockingSettings(), blocked))
        assertTrue(isCallBlocked("4155550102", isSavedContact = false, CallBlockingSettings(), blocked))
        assertFalse(isCallBlocked("+14155550103", isSavedContact = true, CallBlockingSettings(), blocked))
        // An individual block applies even to saved contacts and with both toggles off.
        assertTrue(isNumberBlocked("+14155550102", blocked))
        // Hidden and non-dialable callers never match an individual number.
        assertFalse(isCallBlocked(null, isSavedContact = false, CallBlockingSettings(), blocked))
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
        // Even as call waiting, a blocked caller plays no tone.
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
