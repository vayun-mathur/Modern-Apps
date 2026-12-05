package com.vayunmathur.clock.sync

import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConduitSyncTriggerHandlerTest {
    @Test
    fun `the sync trigger for clock invokes publish`() {
        var publishes = 0
        val handled =
            ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, ConduitSyncTriggerHandler.APP_ID) {
                publishes++
            }
        assertTrue(handled)
        assertEquals(1, publishes)
        assertEquals("clock", ConduitSyncTriggerHandler.APP_ID)
    }

    @Test
    fun `other apps and other actions do not invoke publish`() {
        var publishes = 0
        assertFalse(ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, "notes") { publishes++ })
        assertFalse(ConduitSyncTriggerHandler.handle("com.example.OTHER", "clock") { publishes++ })
        assertFalse(ConduitSyncTriggerHandler.handle(null, null) { publishes++ })
        assertEquals(0, publishes)
    }
}
