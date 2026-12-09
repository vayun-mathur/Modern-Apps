package com.vayunmathur.camera.sync

import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenOnPhoneReceiverTest {
    @Test
    fun openActionLaunchesAndOthersAreIgnored() {
        var launches = 0
        assertTrue(OpenOnPhoneHandler.handle(OpenOnPhoneHandler.ACTION) { launches++ })
        assertEquals(1, launches)
        assertFalse(OpenOnPhoneHandler.handle("com.example.OTHER") { launches++ })
        assertFalse(OpenOnPhoneHandler.handle(null) { launches++ })
        assertEquals(1, launches)
    }

    @Test
    fun syncTriggerOnlyStartsForCameraAppId() {
        var starts = 0
        assertEquals("camera", ConduitSyncTriggerHandler.APP_ID)
        assertTrue(
            ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, "camera") { starts++ },
        )
        assertEquals(1, starts)
        assertFalse(ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, "clock") { starts++ })
        assertFalse(ConduitSyncTriggerHandler.handle("com.example.OTHER", "camera") { starts++ })
        assertFalse(ConduitSyncTriggerHandler.handle(null, null) { starts++ })
        // Watch devices must ignore the phone-side sync trigger completely.
        assertFalse(ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, "camera", isWatch = true) { starts++ })
        assertEquals(1, starts)
    }
}
