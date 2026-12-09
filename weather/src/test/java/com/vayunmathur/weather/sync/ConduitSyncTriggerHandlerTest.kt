package com.vayunmathur.weather.sync

import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConduitSyncTriggerHandlerTest {
    @Test
    fun `the sync trigger for weather invokes publish`() {
        var publishes = 0
        val handled =
            ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, ConduitSyncTriggerHandler.APP_ID) {
                publishes++
            }
        assertTrue(handled)
        assertEquals(1, publishes)
        assertEquals("weather", ConduitSyncTriggerHandler.APP_ID)
    }

    @Test
    fun `other apps and other actions do not invoke publish`() {
        var publishes = 0
        assertFalse(ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, "clock") { publishes++ })
        assertFalse(ConduitSyncTriggerHandler.handle("com.example.OTHER", "weather") { publishes++ })
        assertFalse(ConduitSyncTriggerHandler.handle(null, null) { publishes++ })
        assertEquals(0, publishes)
    }

    @Test
    fun `watch devices ignore phone sync trigger`() {
        var publishes = 0
        val handled =
            ConduitSyncTriggerHandler.handle(
                action = ConduitSync.ACTION,
                appId = ConduitSyncTriggerHandler.APP_ID,
                isWatch = true,
            ) {
                publishes++
            }
        assertFalse(handled)
        assertEquals(0, publishes)
    }
}
