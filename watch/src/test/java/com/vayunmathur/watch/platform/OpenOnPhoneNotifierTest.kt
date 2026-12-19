package com.vayunmathur.watch.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class OpenOnPhoneNotifierTest {
    @Test
    fun `fallbackAppLabel capitalizes the trailing package segment`() {
        assertEquals("Camera", OpenOnPhoneNotifier.fallbackAppLabel("com.vayunmathur.camera"))
        assertEquals("Notes", OpenOnPhoneNotifier.fallbackAppLabel("com.vayunmathur.notes"))
    }

    @Test
    fun `notificationIdFor stays bounded and distinguishes apps`() {
        val cam = OpenOnPhoneNotifier.notificationIdFor("com.vayunmathur.camera")
        val notes = OpenOnPhoneNotifier.notificationIdFor("com.vayunmathur.notes")
        assertNotEquals(cam, notes)
        assertTrue(cam >= 0x5760)
        assertTrue(notes >= 0x5760)
    }
}
