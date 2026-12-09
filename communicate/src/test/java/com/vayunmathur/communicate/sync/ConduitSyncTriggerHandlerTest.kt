package com.vayunmathur.communicate.sync

import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConduitSyncTriggerHandlerTest {
    @Test
    fun `the sync trigger for communicate invokes publish`() {
        var publishes = 0
        val handled =
            ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, ConduitSyncTriggerHandler.APP_ID) {
                publishes++
            }
        assertTrue(handled)
        assertEquals(1, publishes)
        assertEquals("communicate", ConduitSyncTriggerHandler.APP_ID)
    }

    @Test
    fun `other apps and other actions do not invoke publish`() {
        var publishes = 0
        assertFalse(ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, "clock") { publishes++ })
        assertFalse(ConduitSyncTriggerHandler.handle("com.example.OTHER", "communicate") { publishes++ })
        assertFalse(ConduitSyncTriggerHandler.handle(null, null) { publishes++ })
        assertEquals(0, publishes)
    }

    @Test
    fun `sync trigger is ignored on watch form factor`() {
        var publishes = 0
        assertFalse(
            ConduitSyncTriggerHandler.handle(
                action = ConduitSync.ACTION,
                appId = ConduitSyncTriggerHandler.APP_ID,
                isWatch = true,
            ) {
                publishes++
            },
        )
        assertEquals(0, publishes)
    }
}
