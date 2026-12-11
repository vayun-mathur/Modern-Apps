package com.vayunmathur.watch.service

import kotlin.test.Test
import kotlin.test.assertFalse

class WatchFacesBridgeTest {
    @Test
    fun `stop is idempotent and ops return false when disconnected`() {
        WatchFacesBridge.stop()
        WatchFacesBridge.stop()
        assertFalse(WatchFacesBridge.isConnected.value)
        assertFalse(WatchFacesBridge.selectFace("com.vayunmathur.watch/.AnalogWatchFaceService"))
        assertFalse(WatchFacesBridge.pushFace("analog"))
        assertFalse(WatchFacesBridge.openPicker())
    }
}
