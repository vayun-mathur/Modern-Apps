package com.vayunmathur.watch.platform

import android.content.Intent
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BootReceiverTest {
    @Test
    fun `isSupportedBootAction accepts only boot completed and package replaced`() {
        assertTrue(isSupportedBootAction(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(isSupportedBootAction(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(isSupportedBootAction(null))
        assertFalse(isSupportedBootAction(""))
        assertFalse(isSupportedBootAction(Intent.ACTION_VIEW))
        assertFalse(isSupportedBootAction("com.example.SPOOFED_ACTION"))
    }
}
